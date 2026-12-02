package com.tpj.millcar

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/** A kezdőoldal (belső launcher) appjai: a beállításokban kipipáltak, vagy egy alapkészlet. */
object Home {
    private val defaults = listOf(
        WAZE, "com.todoist", "com.samsung.android.messaging", "com.google.android.apps.messaging",
        "com.whatsapp", "com.facebook.orca", "com.spotify.music", "com.google.android.apps.youtube.music",
        "com.google.android.youtube", "com.tpj.millmusic", "com.google.android.apps.maps",
    )

    fun apps(c: Context): List<String> {
        val saved = App.I.pref("home_apps")
        val list = if (saved.isBlank()) defaults else saved.split(',')
        return list.filter { it.isNotBlank() && c.packageManager.getLaunchIntentForPackage(it) != null }
    }
}

/**
 * Liquid glass autós felület. Az alsó sáv mindig látszik. Nézetek:
 *  - DRIVE: a keret (Waze vagy más app) + jobbra a zenepanel
 *  - HOME:  belső launcher a teljes felső részen
 *  - PHONE: balra autós telefon panel, jobbra a Waze
 * A méretek a beállításokban állíthatók (élő előnézettel), a fő képernyőn nincs húzható elem.
 */
class MainActivity : Activity() {
    enum class Mode { DRIVE, HOME, PHONE, LISTS }

    private val M = LinearLayout.LayoutParams.MATCH_PARENT
    private val WC = LinearLayout.LayoutParams.WRAP_CONTENT

    private lateinit var root: LinearLayout
    private lateinit var topArea: FrameLayout
    private lateinit var phonePanel: GlassPanel
    private lateinit var appPanel: GlassPanel
    private lateinit var music: GlassPanel
    private lateinit var homePanel: GlassPanel
    private lateinit var dock: GlassPanel
    private lateinit var phoneView: PhoneView
    private lateinit var homeGrid: LinearLayout
    private lateinit var listPanel: GlassPanel
    private lateinit var listGrid: LinearLayout
    private lateinit var tex: TextureView
    private lateinit var overlay: LinearLayout
    private lateinit var overlayText: TextView
    private lateinit var overlayBtn: TextView

    // zenepanel
    private lateinit var mBox: LinearLayout
    private lateinit var mTitle: TextView
    private lateinit var mArtist: TextView
    private lateinit var progress: ProgressLine
    private lateinit var ctl: List<TextView>
    private lateinit var pills: List<TextView>

    private data class DockItem(val key: String, val ic: TextView, val lb: TextView)
    private val dockItems = mutableListOf<DockItem>()

    private var mode = Mode.DRIVE
    private var frameApp: String? = null
    private var homeKey = ""

    private var surface: Surface? = null
    private var displayId = -1
    private var started = false
    private var appliedDpi = 0
    private val dpi get() = (resources.displayMetrics.densityDpi * Layout.appScale).toInt().coerceAtLeast(120)

    private val tick = object : Runnable {
        override fun run() {
            refreshProgress()
            if (mode == Mode.PHONE) phoneView.tick()
            App.I.ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        App.main = this
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(build())
        hideStatusBar()
        setMode(if (intent?.getStringExtra("mode") == "phone") Mode.PHONE else Mode.DRIVE)
        WazeHost.onReady = { tryStart() }
        WazeHost.onStateChange = { refreshOverlay() }
        WazeHost.bind()
        CallMonitor.start(this)
        CallMonitor.onChange = {
            runOnUiThread {
                if (CallMonitor.active && mode != Mode.PHONE) setMode(Mode.PHONE)
                phoneView.refresh()
            }
        }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.getStringExtra("mode") == "phone") setMode(Mode.PHONE)
    }

    // ================= felépítés =================

    private fun build(): View {
        val frame = FrameLayout(this).apply { setBackgroundColor(BG) }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(2); setPadding(p, p, p, p)
        }
        frame.addView(root, FrameLayout.LayoutParams(M, M))

        topArea = FrameLayout(this)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        phoneView = PhoneView(this) { startActivity(Intent(this, VoiceActivity::class.java)) }
        phonePanel = GlassPanel(this).also { it.setContent(phoneView, 2) }
        row.addView(phonePanel, LinearLayout.LayoutParams(0, M, 1f))
        appPanel = GlassPanel(this).also { it.setContent(buildAppFrame(), 2) }
        row.addView(appPanel, LinearLayout.LayoutParams(0, M, 1f))
        music = GlassPanel(this).also { it.setContent(buildMusic(), 6) }
        row.addView(music, LinearLayout.LayoutParams(0, M))
        topArea.addView(row, FrameLayout.LayoutParams(M, M))

        homeGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        homePanel = GlassPanel(this).also {
            it.setContent(ScrollView(this).apply { isFillViewport = true; addView(homeGrid) }, 8)
            it.visibility = View.GONE
        }
        topArea.addView(homePanel, FrameLayout.LayoutParams(M, M))

        listGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listPanel = GlassPanel(this).also {
            it.setContent(ScrollView(this).apply { isFillViewport = true; addView(listGrid) }, 10)
            it.visibility = View.GONE
        }
        topArea.addView(listPanel, FrameLayout.LayoutParams(M, M))
        root.addView(topArea, LinearLayout.LayoutParams(M, 0, 1f))

        dock = GlassPanel(this).also { it.setContent(buildDock(), 2) }
        root.addView(dock, LinearLayout.LayoutParams(M, 0))

        root.addOnLayoutChangeListener { _, l, t, r, bt, ol, ot, or_, ob ->
            if (r - l != or_ - ol || bt - t != ob - ot) root.post { applySizes() }
        }
        return frame
    }

    private fun buildAppFrame(): View {
        val f = FrameLayout(this)
        tex = TextureView(this).apply {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(16).toFloat()) }
            }
            clipToOutline = true
            surfaceTextureListener = texListener
            setOnTouchListener { _, e -> sendTouch(e); true }
        }
        f.addView(tex, FrameLayout.LayoutParams(M, M))

        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF0E0C10.toInt())
        }
        overlayText = label("Waze indítása…", 17f, DIM).apply { gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), dp(12)) }
        overlayBtn = button("Shizuku engedély", 16f) { overlayAction() }
        overlay.addView(overlayText)
        overlay.addView(overlayBtn, LinearLayout.LayoutParams(WC, WC))
        f.addView(overlay, FrameLayout.LayoutParams(M, M))
        return f
    }

    private fun buildMusic(): View {
        mBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mTitle = label("", 22f).apply {
            maxLines = 3; ellipsize = TextUtils.TruncateAt.END
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setOnClickListener { openInFrame(musicIntent()) }
        }
        mArtist = label("", 14f, DIM).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        mBox.addView(mTitle); mBox.addView(mArtist)
        progress = ProgressLine(this)
        mBox.addView(progress, LinearLayout.LayoutParams(M, dp(6)).apply { topMargin = dp(8) })

        val pr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pills = listOf("☰  Listák" to { setMode(Mode.LISTS) },
            "◉  Keresés" to { startActivity(Intent(this, VoiceActivity::class.java).putExtra("mode", "music")) }).mapIndexed { i, (t, f) ->
            button(t, 15f, ACC) { f() }.also {
                pr.addView(it, LinearLayout.LayoutParams(0, WC, 1f).apply { if (i > 0) marginStart = dp(6) })
            }
        }
        mBox.addView(pr, LinearLayout.LayoutParams(M, WC).apply { topMargin = dp(10) })
        mBox.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        ctl = listOf("⏮\uFE0E" to "previous", "▶\uFE0E" to "toggle", "⏭\uFE0E" to "next").map { (g, a) ->
            glyph(g, 18f).apply { setOnClickListener { Media.act(this@MainActivity, a) } }
                .also { row.addView(it, LinearLayout.LayoutParams(0, WC, 1f)) }
        }
        mBox.addView(row, LinearLayout.LayoutParams(M, WC))
        return mBox
    }

    /** Lejátszási listák: a beállításokban felírt nevek nagy gombokként + a zeneapp megnyitása. */
    private fun buildLists() {
        listGrid.removeAllViews()
        val names = App.I.pref("playlists").lines().map { it.trim() }.filter { it.isNotEmpty() }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(label("Lejátszási listák", 24f), LinearLayout.LayoutParams(0, WC, 1f))
        head.addView(button("Zeneapp megnyitása", 16f) { openInFrame(musicIntent()); setMode(Mode.DRIVE) })
        head.addView(button("✕", 18f) { setMode(Mode.DRIVE) }, LinearLayout.LayoutParams(WC, WC).apply { marginStart = dp(8) })
        listGrid.addView(head)
        if (names.isEmpty()) {
            listGrid.addView(label("Írd be a listáid nevét: ⚙ → Lejátszási listák", 17f, DIM).apply { setPadding(0, dp(24), 0, 0) })
            return
        }
        names.chunked(3).forEach { chunk ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { n ->
                r.addView(button(n, 20f) {
                    thread { val res = Media.playFromSearch(this, n, "playlist"); runOnUiThread { Toast.makeText(this, res, Toast.LENGTH_SHORT).show() } }
                    setMode(Mode.DRIVE)
                }.apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END },
                    LinearLayout.LayoutParams(0, dp(92), 1f).apply { marginEnd = dp(8) })
            }
            repeat(3 - chunk.size) { r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
            listGrid.addView(r, LinearLayout.LayoutParams(M, WC).apply { topMargin = dp(12) })
        }
    }

    private fun buildDock(): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val items = listOf<Triple<String, Pair<String, String>, () -> Unit>>(
            Triple("home", "⌂" to "Kezdő") { setMode(if (mode == Mode.HOME) Mode.DRIVE else Mode.HOME) },
            Triple("waze", "➤" to "Waze") { openInFrame(packageManager.getLaunchIntentForPackage(WAZE)); setMode(Mode.DRIVE) },
            Triple("phone", "✆" to "Telefon") { setMode(if (mode == Mode.PHONE) Mode.DRIVE else Mode.PHONE) },
            Triple("music", "♫" to "Zene") { openInFrame(musicIntent()); setMode(Mode.DRIVE) },
            Triple("back", "↩︎" to "Vissza") { back() },
            Triple("haiku", "◉" to "Haiku") { startActivity(Intent(this, VoiceActivity::class.java)) },
            Triple("settings", "⚙︎" to "Beáll.") { startActivity(Intent(this, SettingsActivity::class.java)) },
        )
        for ((key, gl, act) in items) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                setOnClickListener { act() }
            }
            val ic = glyph(gl.first, 26f)
            val lb = label(gl.second, 12f, DIM).apply { gravity = Gravity.CENTER; maxLines = 1 }
            col.addView(ic); col.addView(lb)
            row.addView(col, LinearLayout.LayoutParams(0, M, 1f))
            dockItems.add(DockItem(key, ic, lb))
        }
        return row
    }

    /** A kezdőoldal app-rácsa (a kipipált appokkal). */
    private fun buildHome() {
        val pkgs = Home.apps(this)
        val key = pkgs.joinToString(",") + "@" + homePanel.height
        if (key == homeKey) return
        homeKey = key
        homeGrid.removeAllViews()
        if (pkgs.isEmpty()) {
            homeGrid.addView(label("Válassz appokat: ⚙ → Kezdőoldal appjai", 18f, DIM).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(M, M))
            return
        }
        val cols = 6
        val h = (homePanel.height - 2 * homePanel.glowPad).coerceAtLeast(dp(200))
        val iconPx = (h * 0.22f).toInt().coerceIn(dp(48), dp(110))
        pkgs.chunked(cols).forEach { chunk ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { pkg ->
                val t = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    setOnClickListener { openInFrame(packageManager.getLaunchIntentForPackage(pkg)); setMode(Mode.DRIVE) }
                }
                val ic = ImageView(this).apply {
                    setImageDrawable(runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull())
                    val p = iconPx / 7; setPadding(p, p, p, p)
                    background = neonBox(22, CARD, 1)
                }
                t.addView(ic, LinearLayout.LayoutParams(iconPx, iconPx))
                val name = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
                t.addView(label(name, 14f).apply {
                    gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, iconPx * 0.17f)
                    setPadding(0, dp(6), 0, 0)
                })
                r.addView(t, LinearLayout.LayoutParams(0, WC, 1f))
            }
            repeat(cols - chunk.size) { r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
            homeGrid.addView(r, LinearLayout.LayoutParams(M, WC).apply { topMargin = dp(14) })
        }
    }

    // ================= nézetek és méretek =================

    private fun setMode(m: Mode) {
        mode = m
        homePanel.visibility = if (m == Mode.HOME) View.VISIBLE else View.GONE
        listPanel.visibility = if (m == Mode.LISTS) View.VISIBLE else View.GONE
        if (m == Mode.LISTS) buildLists()
        phonePanel.visibility = if (m == Mode.PHONE) View.VISIBLE else View.GONE
        music.visibility = if (m == Mode.DRIVE) View.VISIBLE else View.GONE
        if (m == Mode.HOME) root.post { buildHome() }
        if (m == Mode.PHONE) {
            phoneView.refresh()
            if (frameApp != null && frameApp != WAZE) openInFrame(packageManager.getLaunchIntentForPackage(WAZE))
        }
        val active = when (m) { Mode.HOME -> "home"; Mode.PHONE -> "phone"; Mode.LISTS -> "music"; Mode.DRIVE -> if (frameApp == WAZE || frameApp == null) "waze" else "" }
        dockItems.forEach { d ->
            val on = d.key == active
            d.lb.setTextColor(if (on) ORANGE else DIM)
            d.ic.alpha = if (on) 1f else 0.8f
        }
        applySizes()
    }

    private fun back() {
        if (mode != Mode.DRIVE) { setMode(Mode.DRIVE); return }
        thread { runCatching { WazeHost.svc?.key(KeyEvent.KEYCODE_BACK) } }
    }

    /** Panelméretek a beállításokból + arányos ikon/szöveg méretek. */
    private fun applySizes() {
        val w = root.width; val h = root.height
        if (w == 0 || h == 0) return
        applyGap()
        val mw = (w * Layout.musicFrac).toInt()
        val dh = (h * Layout.dockFrac).toInt()
        (music.layoutParams as LinearLayout.LayoutParams).let { if (it.width != mw) { it.width = mw; music.layoutParams = it } }
        (dock.layoutParams as LinearLayout.LayoutParams).let { if (it.height != dh) { it.height = dh; dock.layoutParams = it } }

        val inner = (mw - 2 * music.glowPad).coerceAtLeast(1)
        val base = inner * 0.085f
        mTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * 1.55f)
        mArtist.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * 0.85f)
        pills.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * 0.95f) }
        ctl.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * 1.15f) }
        val pad = (base * 0.6f).toInt()
        mBox.setPadding(pad, pad, pad, pad)

        val innerH = (dh - 2 * dock.glowPad).coerceAtLeast(1)
        dockItems.forEach { d ->
            d.ic.setTextSize(TypedValue.COMPLEX_UNIT_PX, innerH * 0.42f)
            d.lb.setTextSize(TypedValue.COMPLEX_UNIT_PX, innerH * 0.17f)
        }
        if (mode == Mode.HOME) root.post { buildHome() }
    }

    /** A beállított hézag: fél-fél hézag minden panel körül + a képernyő szélén. */
    private fun applyGap() {
        val half = dp(Layout.gapDp) / 2
        val rest = dp(Layout.gapDp) - half
        if (root.paddingLeft != half) root.setPadding(half, half, half, half)
        fun set(v: View) {
            val lp = v.layoutParams as? android.view.ViewGroup.MarginLayoutParams ?: return
            if (lp.leftMargin != rest || lp.topMargin != rest) {
                lp.setMargins(rest, rest, rest, rest); v.layoutParams = lp
            }
        }
        listOf(phonePanel, appPanel, music, homePanel, listPanel, dock).forEach { set(it) }
    }

    // ================= virtuális kijelző (appok a keretben) =================

    private val texListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
            st.setDefaultBufferSize(w, h)
            surface = Surface(st)
            tryStart()
        }
        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
            st.setDefaultBufferSize(w, h)
            val s = WazeHost.svc ?: return
            val d = dpi; appliedDpi = d
            thread { runCatching { s.resize(w, h, d) } }
        }
        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
            val s = WazeHost.svc
            val old = surface
            surface = null
            thread { runCatching { s?.setSurface(null) }; old?.release() }
            return true
        }
        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
    }

    private fun tryStart() {
        val s = WazeHost.svc ?: return refreshOverlay()
        val sf = surface ?: return
        val w = tex.width; val h = tex.height
        if (w <= 0 || h <= 0) return
        val d = dpi; appliedDpi = d
        thread {
            val id = runCatching { s.start(sf, w, h, d) }.getOrDefault(-1)
            var err = if (id < 0) runCatching { s.status() }.getOrDefault("ismeretlen hiba") else ""
            if (id >= 0 && !started) {
                val cmp = packageManager.getLaunchIntentForPackage(WAZE)?.component?.flattenToShortString()
                if (cmp == null) err = "A Waze nincs telepítve"
                else {
                    val r = runCatching { s.launch(cmp) }.getOrDefault("hiba")
                    if (r == "ok") { started = true; frameApp = WAZE } else err = r
                }
            }
            runOnUiThread { displayId = id; refreshOverlay(err) }
        }
    }

    /** Ha a beállításokban változott a méret, a futó kijelzőt is átméretezi. */
    private fun applyDpi() {
        val s = WazeHost.svc ?: return
        val d = dpi
        if (d == appliedDpi || displayId < 0 || tex.width <= 0) return
        appliedDpi = d
        val w = tex.width; val h = tex.height
        thread { runCatching { s.resize(w, h, d) } }
    }

    private fun refreshOverlay(err: String = "") {
        val st = WazeHost.state()
        when {
            st == "ok" && err.isEmpty() && displayId >= 0 -> overlay.visibility = View.GONE
            st == "ok" && err.isEmpty() -> { overlay.visibility = View.VISIBLE; overlayText.text = "Waze indítása…"; overlayBtn.visibility = View.GONE }
            else -> {
                overlay.visibility = View.VISIBLE
                overlayText.text = if (err.isNotEmpty()) "Nem sikerült a keretben indítani:\n$err" else st
                overlayBtn.visibility = View.VISIBLE
                overlayBtn.text = when (st) {
                    "Nincs Shizuku-engedély" -> "Shizuku engedély"
                    "ok", "Kapcsolódás…" -> "Waze külön megnyitása"
                    else -> "Shizuku megnyitása"
                }
            }
        }
    }

    private fun overlayAction() {
        when (WazeHost.state()) {
            "Nincs Shizuku-engedély" -> WazeHost.requestPermission()
            "A Shizuku nem fut" -> packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { startActivity(it) }
                ?: Toast.makeText(this, "Telepítsd a Shizukut", Toast.LENGTH_LONG).show()
            else -> packageManager.getLaunchIntentForPackage(WAZE)?.let { startActivity(it) }
        }
    }

    /** Érintés továbbítása a virtuális kijelzőre (a keret és a kijelző mérete azonos). */
    private fun sendTouch(e: MotionEvent) {
        val s = WazeHost.svc ?: return
        if (displayId < 0) return
        val n = e.pointerCount
        val props = Array(n) { i -> MotionEvent.PointerProperties().also { e.getPointerProperties(i, it); it.toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(n) { i -> MotionEvent.PointerCoords().also { e.getPointerCoords(i, it) } }
        val ev = MotionEvent.obtain(e.downTime, e.eventTime, e.action, n, props, coords, 0, 0, 1f, 1f, 0, 0,
            InputDevice.SOURCE_TOUCHSCREEN, 0)
        runCatching { s.touch(ev) }
        ev.recycle()
    }

    /** App megnyitása a keretben; ha nincs virtuális kijelző, a szokásos módon. */
    private fun openInFrame(i: Intent?) {
        if (i == null) { Toast.makeText(this, "Az app nincs telepítve", Toast.LENGTH_SHORT).show(); return }
        val ri = packageManager.resolveActivity(i, 0)
        val s = WazeHost.svc
        if (ri == null || s == null || displayId < 0) {
            runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        val pkg = ri.activityInfo.packageName
        val cmp = ComponentName(pkg, ri.activityInfo.name).flattenToShortString()
        frameApp = pkg
        thread {
            val r = runCatching { s.launch(cmp) }.getOrDefault("hiba")
            if (r != "ok") runOnUiThread { Toast.makeText(this, r, Toast.LENGTH_LONG).show() }
        }
    }

    private fun musicIntent(): Intent? =
        listOf("com.tpj.millmusic", Media.ctrl?.packageName).firstNotNullOfOrNull { p ->
            p?.let { packageManager.getLaunchIntentForPackage(it) }
        }

    // ================= zene =================

    private fun refreshMusic() {
        mTitle.text = Media.title().ifEmpty { "Nincs zene" }
        mArtist.text = Media.artist().ifEmpty { Media.ctrl?.packageName ?: "" }
        ctl[1].text = if (Media.playing) "⏸︎" else "▶︎"
        refreshProgress()
    }

    private fun refreshProgress() {
        val c = Media.ctrl
        val dur = c?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val st = c?.playbackState
        if (dur <= 0 || st == null) { progress.frac = 0f; return }
        var pos = st.position
        if (st.state == PlaybackState.STATE_PLAYING) pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        progress.frac = (pos.toFloat() / dur).coerceIn(0f, 1f)
    }

    // ================= életciklus =================

    override fun onResume() {
        super.onResume()
        Media.onChange = { refreshMusic() }
        if (!Media.init(this)) { mTitle.text = "Zenéhez: ⚙ → Értesítés-hozzáférés"; mArtist.text = "" } else refreshMusic()
        App.I.ui.removeCallbacks(tick); App.I.ui.post(tick)
        WazeHost.bind()
        CallMonitor.start(this)
        refreshOverlay()
        homeKey = ""
        listOf(phonePanel, appPanel, music, homePanel, listPanel, dock).forEach { it.restartGlow() }
        root.post { applySizes(); applyDpi() }
        if (mode == Mode.PHONE) phoneView.refresh()
    }

    /** Felső értesítési sáv elrejtése (lehúzással átmenetileg előjön); az alsó navigáció marad. */
    private fun hideStatusBar() {
        window.insetsController?.let {
            it.hide(android.view.WindowInsets.Type.statusBars())
            it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideStatusBar()
    }

    override fun onPause() {
        super.onPause()
        App.I.ui.removeCallbacks(tick)
    }

    override fun onDestroy() {
        if (App.main === this) App.main = null
        Media.onChange = null
        CallMonitor.onChange = null
        WazeHost.onReady = null
        WazeHost.onStateChange = null
        WazeHost.unbind()
        super.onDestroy()
    }
}

/** Vékony, narancs izzású haladásjelző. */
class ProgressLine(c: Context) : View(c) {
    var frac = 0f
        set(v) { field = v; invalidate() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = NEON; setShadowLayer(8f, 0f, 0f, NEON) }
    private val r = RectF()
    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }
    override fun onDraw(cv: Canvas) {
        val h = height * 0.5f; val y = height / 2f; val rad = h / 2
        r.set(0f, y - h / 2, width.toFloat(), y + h / 2); cv.drawRoundRect(r, rad, rad, track)
        r.set(0f, y - h / 2, width * frac, y + h / 2); cv.drawRoundRect(r, rad, rad, fill)
    }
}

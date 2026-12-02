package com.tpj.millcar

import android.app.Activity
import android.content.ComponentName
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
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/**
 * Liquid glass autós felület:
 *  - balra/fent: az appokat (Waze) egy virtuális kijelzőn futtató keret (Shizuku)
 *  - jobbra: átméretezhető zenepanel
 *  - alul: átméretezhető ikonsáv
 * A fogantyúkkal húzva a panelek mérete és bennük az ikonok/szövegek arányosan változnak.
 */
class MainActivity : Activity() {
    private val M = LinearLayout.LayoutParams.MATCH_PARENT

    private lateinit var root: LinearLayout
    private lateinit var appPanel: GlassPanel
    private lateinit var music: GlassPanel
    private lateinit var dock: GlassPanel
    private lateinit var tex: TextureView
    private lateinit var overlay: LinearLayout
    private lateinit var overlayText: TextView
    private lateinit var overlayBtn: TextView

    // zenepanel
    private lateinit var mBox: LinearLayout
    private lateinit var art: ImageView
    private lateinit var mTitle: TextView
    private lateinit var mArtist: TextView
    private lateinit var progress: ProgressLine
    private lateinit var ctl: List<TextView>
    private val dockItems = mutableListOf<Pair<TextView, TextView>>()

    private var musicFrac = 0.28f
    private var dockFrac = 0.19f

    private var surface: Surface? = null
    private var displayId = -1
    private var started = false
    private val dpi get() = resources.displayMetrics.densityDpi

    private val tick = object : Runnable {
        override fun run() { refreshProgress(); App.I.ui.postDelayed(this, 1000) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        App.main = this
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        musicFrac = App.I.pref("music_frac", "0.28").toFloatOrNull() ?: 0.28f
        dockFrac = App.I.pref("dock_frac", "0.19").toFloatOrNull() ?: 0.19f
        setContentView(build())
        WazeHost.onReady = { tryStart() }
        WazeHost.onStateChange = { refreshOverlay() }
        WazeHost.bind()
    }

    // ================= felépítés =================

    private fun build(): View {
        val frame = FrameLayout(this).apply { setBackgroundColor(BG) }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(4); setPadding(p, p, p, p)
            clipChildren = false
        }
        frame.addView(root, FrameLayout.LayoutParams(M, M))

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        appPanel = GlassPanel(this).also { it.setContent(buildAppFrame(), 2) }
        top.addView(appPanel, LinearLayout.LayoutParams(0, M, 1f))
        top.addView(handle(vertical = true), LinearLayout.LayoutParams(dp(14), M))
        music = GlassPanel(this).also { it.setContent(buildMusic(), 6) }
        top.addView(music, LinearLayout.LayoutParams(0, M))
        root.addView(top, LinearLayout.LayoutParams(M, 0, 1f))

        root.addView(handle(vertical = false), LinearLayout.LayoutParams(M, dp(14)))
        dock = GlassPanel(this).also { it.setContent(buildDock(), 2) }
        root.addView(dock, LinearLayout.LayoutParams(M, 0))

        root.addOnLayoutChangeListener { _, l, t, r, bt, ol, ot, or_, ob ->
            if (r - l != or_ - ol || bt - t != ob - ot) applySizes()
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
        overlay.addView(overlayBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        f.addView(overlay, FrameLayout.LayoutParams(M, M))
        return f
    }

    private fun buildMusic(): View {
        mBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setOnClickListener { openInFrame(musicIntent()) }
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = neonBox(12, 0x30FF8A1E)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        head.addView(art, LinearLayout.LayoutParams(dp(48), dp(48)))
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mTitle = label("", 16f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        mArtist = label("", 13f, DIM).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        txt.addView(mTitle); txt.addView(mArtist)
        head.addView(txt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
        mBox.addView(head)

        mBox.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        progress = ProgressLine(this)
        mBox.addView(progress, LinearLayout.LayoutParams(M, dp(6)))
        mBox.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        ctl = listOf("⏮︎" to "previous", "▶︎" to "toggle", "⏭︎" to "next").map { (g, a) ->
            glyph(g, 30f).apply { setOnClickListener { Media.act(this@MainActivity, a) } }
                .also { row.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
        }
        mBox.addView(row, LinearLayout.LayoutParams(M, LinearLayout.LayoutParams.WRAP_CONTENT))
        return mBox
    }

    private fun buildDock(): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val items = listOf<Triple<String, String, () -> Unit>>(
            Triple("➤", "Waze") { openInFrame(packageManager.getLaunchIntentForPackage(WAZE)) },
            Triple("↩︎", "Vissza") { thread { runCatching { WazeHost.svc?.key(KeyEvent.KEYCODE_BACK) } } },
            Triple("♫", "Zene") { openInFrame(musicIntent()) },
            Triple("✆", "Telefon") { openInFrame(Intent(Intent.ACTION_DIAL)) },
            Triple("✉︎", "Üzenet") { openInFrame(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)) },
            Triple("✔︎", "Todoist") { openInFrame(packageManager.getLaunchIntentForPackage("com.todoist")) },
            Triple("◉", "Haiku") { startActivity(Intent(this, VoiceActivity::class.java)) },
            Triple("⚙︎", "Beáll.") { startActivity(Intent(this, SettingsActivity::class.java)) },
        )
        for ((g, name, act) in items) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                setOnClickListener { act() }
            }
            val ic = glyph(g, 26f)
            val lb = label(name, 12f, DIM).apply { gravity = Gravity.CENTER; maxLines = 1 }
            col.addView(ic); col.addView(lb)
            row.addView(col, LinearLayout.LayoutParams(0, M, 1f))
            dockItems.add(ic to lb)
        }
        return row
    }

    /** Fogantyú: húzással állítja a zenepanel szélességét / az alsó sáv magasságát. */
    private fun handle(vertical: Boolean): View {
        val h = object : View(this) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt() }
            private val r = RectF()
            override fun onDraw(c: Canvas) {
                val cx = width / 2f; val cy = height / 2f
                val l = dp(36) / 2f; val t = dp(4) / 2f
                if (vertical) r.set(cx - t, cy - l, cx + t, cy + l) else r.set(cx - l, cy - t, cx + l, cy + t)
                c.drawRoundRect(r, t, t, p)
            }
        }
        h.setOnTouchListener { _, e ->
            val loc = IntArray(2); root.getLocationOnScreen(loc)
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (vertical) musicFrac = ((loc[0] + root.width - e.rawX) / root.width).coerceIn(0.14f, 0.45f)
                    else dockFrac = ((loc[1] + root.height - e.rawY) / root.height).coerceIn(0.10f, 0.32f)
                    applySizes()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    App.I.setPref("music_frac", musicFrac.toString())
                    App.I.setPref("dock_frac", dockFrac.toString())
                }
            }
            true
        }
        return h
    }

    /** Panelméretek + arányos ikon/szöveg méretek. */
    private fun applySizes() {
        val w = root.width; val h = root.height
        if (w == 0 || h == 0) return
        val mw = (w * musicFrac).toInt()
        val dh = (h * dockFrac).toInt()
        (music.layoutParams as LinearLayout.LayoutParams).let { if (it.width != mw) { it.width = mw; music.layoutParams = it } }
        (dock.layoutParams as LinearLayout.LayoutParams).let { if (it.height != dh) { it.height = dh; dock.layoutParams = it } }

        // zenepanel: a szélességhez igazítva
        val inner = (mw - 2 * music.glowPad).coerceAtLeast(1)
        val base = inner * 0.085f
        mTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, base)
        mArtist.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * 0.8f)
        ctl.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * 2.0f) }
        val a = (base * 2.8f).toInt()
        art.layoutParams = art.layoutParams.apply { width = a; height = a }
        val pad = (base * 0.6f).toInt()
        mBox.setPadding(pad, pad, pad, pad)

        // ikonsáv: a magassághoz igazítva
        val innerH = (dh - 2 * dock.glowPad).coerceAtLeast(1)
        dockItems.forEach { (ic, lb) ->
            ic.setTextSize(TypedValue.COMPLEX_UNIT_PX, innerH * 0.42f)
            lb.setTextSize(TypedValue.COMPLEX_UNIT_PX, innerH * 0.17f)
        }
    }

    // ================= virtuális kijelző (Waze a keretben) =================

    private val texListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
            st.setDefaultBufferSize(w, h)
            surface = Surface(st)
            tryStart()
        }
        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
            st.setDefaultBufferSize(w, h)
            val s = WazeHost.svc ?: return
            thread { runCatching { s.resize(w, h, dpi) } }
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
        thread {
            val id = runCatching { s.start(sf, w, h, dpi) }.getOrDefault(-1)
            var err = if (id < 0) runCatching { s.status() }.getOrDefault("ismeretlen hiba") else ""
            if (id >= 0 && !started) {
                val cmp = packageManager.getLaunchIntentForPackage(WAZE)?.component?.flattenToShortString()
                if (cmp == null) err = "A Waze nincs telepítve"
                else {
                    val r = runCatching { s.launch(cmp) }.getOrDefault("hiba")
                    if (r == "ok") started = true else err = r
                }
            }
            runOnUiThread { displayId = id; refreshOverlay(err) }
        }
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
        val cmp = ComponentName(ri.activityInfo.packageName, ri.activityInfo.name).flattenToShortString()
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
        art.setImageBitmap(Media.art())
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
        refreshOverlay()
    }

    override fun onPause() {
        super.onPause()
        App.I.ui.removeCallbacks(tick)
    }

    override fun onDestroy() {
        if (App.main === this) App.main = null
        Media.onChange = null
        WazeHost.onReady = null
        WazeHost.onStateChange = null
        WazeHost.unbind()
        super.onDestroy()
    }
}

/** Vékony, narancs izzású haladásjelző. */
class ProgressLine(c: android.content.Context) : View(c) {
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

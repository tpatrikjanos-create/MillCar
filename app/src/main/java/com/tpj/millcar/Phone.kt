package com.tpj.millcar

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

data class CallItem(val number: String, val name: String?, val type: Int, val date: Long)

/** Hívásállapot figyelése és hívásvezérlés (fogadás, bontás, hangszóró, némítás). */
object CallMonitor {
    @Volatile var state = TelephonyManager.CALL_STATE_IDLE
    @Volatile var number: String? = null
    @Volatile var name: String? = null
    @Volatile var since = 0L
    @Volatile var ringing = false
    var onChange: (() -> Unit)? = null
    private var registered = false

    @Suppress("DEPRECATION")
    private val listener by lazy {
        object : PhoneStateListener() {
            override fun onCallStateChanged(st: Int, num: String?) {
                val prev = state
                state = st
                if (!num.isNullOrBlank()) { number = num; name = lookupName(App.I, num) }
                ringing = st == TelephonyManager.CALL_STATE_RINGING
                if (st == TelephonyManager.CALL_STATE_OFFHOOK && prev != TelephonyManager.CALL_STATE_OFFHOOK) since = SystemClock.elapsedRealtime()
                if (st == TelephonyManager.CALL_STATE_IDLE) { number = null; name = null; since = 0L }
                onChange?.invoke()
                if (st != TelephonyManager.CALL_STATE_IDLE && prev == TelephonyManager.CALL_STATE_IDLE) bringFront()
            }
        }
    }

    /** Fő szálról hívd. */
    @Suppress("DEPRECATION")
    fun start(c: Context) {
        if (registered) return
        if (c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        runCatching {
            c.getSystemService(TelephonyManager::class.java).listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
            registered = true
        }
    }

    val active get() = state != TelephonyManager.CALL_STATE_IDLE

    /** A gyári hívásképernyő fölé visszahozza a MillCart, telefon nézetben. */
    private fun bringFront() {
        if (App.main == null) return
        App.I.ui.postDelayed({
            runCatching {
                App.I.startActivity(Intent(App.I, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra("mode", "phone"))
            }
        }, 1300)
    }

    fun call(c: Context, num: String, nm: String?) {
        number = num; name = nm ?: lookupName(c, num)
        val ok = c.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val i = Intent(if (ok) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:$num")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { c.startActivity(i) }
        if (ok) bringFront()
    }

    @Suppress("DEPRECATION")
    fun answer(c: Context) { runCatching { c.getSystemService(TelecomManager::class.java).acceptRingingCall() } }

    @Suppress("DEPRECATION")
    fun end(c: Context) { runCatching { c.getSystemService(TelecomManager::class.java).endCall() } }

    fun toggleMute(c: Context): Boolean {
        val am = c.getSystemService(AudioManager::class.java)
        am.isMicrophoneMute = !am.isMicrophoneMute
        return am.isMicrophoneMute
    }

    fun toggleSpeaker(c: Context): Boolean {
        val am = c.getSystemService(AudioManager::class.java)
        val on = am.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        return runCatching {
            if (on) { am.clearCommunicationDevice(); false }
            else {
                am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ?.let { am.setCommunicationDevice(it) }
                true
            }
        }.getOrDefault(on)
    }

    fun lookupName(c: Context, num: String): String? = runCatching {
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val u = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(num))
        c.contentResolver.query(u, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()

    fun recent(c: Context, n: Int = 3): List<CallItem> {
        if (c.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val out = mutableListOf<CallItem>()
        runCatching {
            c.contentResolver.query(CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE),
                null, null, "${CallLog.Calls.DATE} DESC")?.use {
                while (it.moveToNext() && out.size < n) {
                    val num = it.getString(0) ?: continue
                    out.add(CallItem(num, it.getString(1), it.getInt(2), it.getLong(3)))
                }
            }
        }
        return out
    }

    /** Kedvencek a beállításokból: soronként "név<TAB>szám". */
    fun favorites(): List<Pair<String, String>> =
        App.I.pref("fav_contacts").lines().mapNotNull { l ->
            val p = l.split('\t'); if (p.size == 2 && p[1].isNotBlank()) p[0] to p[1] else null
        }
}

/** Autóra optimalizált telefon panel: utolsó 3 hívás, kedvencek, Haiku hívó, saját hívásképernyő. */
class PhoneView(c: Context, private val onHaiku: () -> Unit) : LinearLayout(c) {
    private val normal = LinearLayout(c).apply { orientation = VERTICAL }
    private val callBox = LinearLayout(c).apply { orientation = VERTICAL; gravity = Gravity.CENTER }
    private val recentBox = LinearLayout(c).apply { orientation = VERTICAL }
    private val favBox = LinearLayout(c).apply { orientation = VERTICAL }
    private val callName = c.label("", 30f).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    private val callStatus = c.label("", 20f, ORANGE).apply { gravity = Gravity.CENTER; glow() }
    private val callBtns = LinearLayout(c).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }

    init {
        orientation = VERTICAL
        val p = c.dp(10); setPadding(p, p, p, p)

        val head = LinearLayout(c).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(c.label("Telefon", 24f), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        head.addView(c.button("◉  Haiku hívó", 17f, ACC) { onHaiku() })
        addView(head)

        normal.addView(section("Legutóbbi hívások"))
        normal.addView(recentBox)
        normal.addView(section("Kedvencek"))
        normal.addView(favBox)
        addView(ScrollView(c).apply { addView(normal) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        callBox.addView(callName)
        callBox.addView(callStatus, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(6) })
        callBox.addView(callBtns, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(22) })
        addView(callBox, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        callBox.visibility = GONE
    }

    private fun section(t: String) = context.label(t, 15f, DIM).apply { setPadding(0, context.dp(14), 0, context.dp(6)) }

    /** Listák újratöltése és a hívásképernyő állapota. */
    fun refresh() {
        val c = context
        if (CallMonitor.active) {
            normal.visibility = GONE
            (normal.parent as? ScrollView)?.visibility = GONE
            callBox.visibility = VISIBLE
            callName.text = CallMonitor.name ?: CallMonitor.number ?: "Hívás"
            callBtns.removeAllViews()
            fun b(t: String, bg: Int, f: () -> Unit) = c.button(t, 20f, bg) { f(); App.I.ui.postDelayed({ refresh() }, 400) }.also {
                callBtns.addView(it, LayoutParams(0, c.dp(76), 1f).apply { marginStart = c.dp(6); marginEnd = c.dp(6) })
            }
            if (CallMonitor.ringing) {
                b("Fogadás", 0x5530C060) { CallMonitor.answer(c) }
                b("Elutasítás", 0x66E04040) { CallMonitor.end(c) }
            } else {
                b("Némítás", CARD) { CallMonitor.toggleMute(c) }
                b("Hangszóró", CARD) { CallMonitor.toggleSpeaker(c) }
                b("Bontás", 0x66E04040) { CallMonitor.end(c) }
            }
            tick()
            return
        }
        callBox.visibility = GONE
        (normal.parent as? ScrollView)?.visibility = VISIBLE
        normal.visibility = VISIBLE

        recentBox.removeAllViews()
        val rec = CallMonitor.recent(c)
        if (rec.isEmpty()) recentBox.addView(c.label(
            if (c.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED)
                "Engedélyezd a hívásnaplót: ⚙ → Alap engedélyek" else "Nincs korábbi hívás", 15f, DIM))
        rec.forEach { item ->
            val icon = when (item.type) {
                CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE -> "✕"
                CallLog.Calls.OUTGOING_TYPE -> "↗︎"
                else -> "↙︎"
            }
            val row = LinearLayout(c).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = c.neonBox(14)
                val p = c.dp(12); setPadding(p, p, p, p)
                setOnClickListener { CallMonitor.call(c, item.number, item.name) }
            }
            row.addView(c.glyph(icon, 22f).apply {
                if (item.type == CallLog.Calls.MISSED_TYPE) setTextColor(0xFFFF6B5A.toInt())
            }, LayoutParams(c.dp(36), LayoutParams.WRAP_CONTENT))
            row.addView(c.label(item.name ?: item.number, 20f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(c.label(DateUtils.getRelativeTimeSpanString(item.date).toString(), 13f, DIM))
            recentBox.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = c.dp(8) })
        }

        favBox.removeAllViews()
        val favs = CallMonitor.favorites()
        if (favs.isEmpty()) favBox.addView(c.label("Válassz kedvenceket: ⚙ → Kedvenc névjegyek", 15f, DIM))
        favs.chunked(3).forEach { rowFavs ->
            val row = LinearLayout(c).apply { orientation = HORIZONTAL }
            rowFavs.forEach { (n, num) ->
                val tile = LinearLayout(c).apply {
                    orientation = VERTICAL
                    gravity = Gravity.CENTER
                    background = c.neonBox(16)
                    val p = c.dp(10); setPadding(p, p, p, p)
                    setOnClickListener { CallMonitor.call(c, num, n) }
                }
                val ini = n.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }
                tile.addView(c.glyph(ini.ifEmpty { "?" }, 26f))
                tile.addView(c.label(n, 15f).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                row.addView(tile, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = c.dp(8) })
            }
            repeat(3 - rowFavs.size) { row.addView(android.view.View(c), LayoutParams(0, 1, 1f)) }
            favBox.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = c.dp(8) })
        }
    }

    /** Hívásidő frissítése (másodpercenként). */
    fun tick() {
        if (!CallMonitor.active) return
        callStatus.text = if (CallMonitor.ringing) "Bejövő hívás…"
        else if (CallMonitor.since > 0) DateUtils.formatElapsedTime((SystemClock.elapsedRealtime() - CallMonitor.since) / 1000)
        else "Hívás…"
    }
}

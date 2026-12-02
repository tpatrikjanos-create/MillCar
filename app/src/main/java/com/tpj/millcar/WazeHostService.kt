package com.tpj.millcar

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface

/**
 * Shizuku UserService: NEM az app folyamatában fut, hanem shell (vagy root) jogon.
 * Létrehoz egy virtuális kijelzőt, amelynek képe a MillCar keretébe (Surface) kerül,
 * azon indítja az appokat (Waze), és oda továbbítja az érintéseket.
 * Ugyanaz a módszer, amit a scrcpy --new-display is használ.
 */
class WazeHostService : IWazeHost.Stub() {
    private var vd: VirtualDisplay? = null
    @Volatile private var lastErr = ""

    private val sysCtx: Context? by lazy { runCatching { systemContext() }.onFailure { lastErr = "context: $it" }.getOrNull() }

    private val inject: ((InputEvent) -> Unit)? by lazy {
        runCatching {
            val im: Any = runCatching {
                Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null)!!
            }.getOrElse {
                Class.forName("android.hardware.input.InputManager").getDeclaredMethod("getInstance").invoke(null)!!
            }
            val m = im.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            val f: (InputEvent) -> Unit = { ev -> m.invoke(im, ev, 0) }
            f
        }.onFailure { lastErr = "input: $it" }.getOrNull()
    }
    private val setDisplayId by lazy {
        runCatching { InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType) }.getOrNull()
    }

    override fun destroy() {
        runCatching { vd?.release() }
        System.exit(0)
    }

    override fun start(surface: Surface?, width: Int, height: Int, dpi: Int): Int {
        vd?.let {
            it.surface = surface
            it.resize(width, height, dpi)
            return it.display.displayId
        }
        return try {
            val ctx = ShellContext(sysCtx ?: throw IllegalStateException(lastErr))
            val ctor = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
            ctor.isAccessible = true
            val dm = ctor.newInstance(ctx)
            // PUBLIC | OWN_CONTENT_ONLY | SUPPORTS_TOUCH | ROTATES_WITH_CONTENT | DESTROY_CONTENT_ON_REMOVAL
            var flags = 1 or 8 or 64 or 128 or 256
            // TRUSTED | OWN_DISPLAY_GROUP | ALWAYS_UNLOCKED | TOUCH_FEEDBACK_DISABLED
            if (Build.VERSION.SDK_INT >= 33) flags = flags or 1024 or 2048 or 4096 or 8192
            // OWN_FOCUS | DEVICE_DISPLAY_GROUP
            if (Build.VERSION.SDK_INT >= 34) flags = flags or 16384 or 32768
            val d = dm.createVirtualDisplay("MillCar", width, height, dpi, surface, flags)
            vd = d
            d.display.displayId
        } catch (e: Throwable) {
            lastErr = "display: ${e.cause ?: e}"
            -1
        }
    }

    override fun setSurface(surface: Surface?) { runCatching { vd?.surface = surface } }

    override fun resize(width: Int, height: Int, dpi: Int) { runCatching { vd?.resize(width, height, dpi) } }

    override fun launch(component: String?): String {
        val id = vd?.display?.displayId ?: return "nincs kijelző"
        if (component.isNullOrBlank()) return "nincs app"
        return try {
            val p = ProcessBuilder("am", "start", "--display", id.toString(), "--windowingMode", "1", "-n", component)
                .redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().use { it.readText() }
            p.waitFor()
            if (out.contains("Error")) out.take(200) else "ok"
        } catch (e: Throwable) { "launch: $e" }
    }

    override fun touch(ev: MotionEvent?) {
        ev ?: return
        val id = vd?.display?.displayId ?: return
        runCatching {
            ev.source = InputDevice.SOURCE_TOUCHSCREEN
            setDisplayId?.invoke(ev, id)
            inject?.invoke(ev)
        }
        ev.recycle()
    }

    override fun key(keyCode: Int) {
        val id = vd?.display?.displayId ?: return
        val t = SystemClock.uptimeMillis()
        for (a in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val k = KeyEvent(t, t, a, keyCode, 0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD)
            runCatching { setDisplayId?.invoke(k, id); inject?.invoke(k) }
        }
    }

    override fun status(): String =
        if (lastErr.isNotEmpty()) lastErr else "ok, uid=${Process.myUid()}, display=${vd?.display?.displayId ?: "-"}"

    // ---- a shell folyamatnak nincs saját Contextje: a scrcpy módszerével készítünk egyet ----

    private fun systemContext(): Context {
        if (Looper.myLooper() == null) Looper.prepare()
        val at = Class.forName("android.app.ActivityThread")
        var cur = at.getMethod("currentActivityThread").invoke(null)
        if (cur == null) {
            val c = at.getDeclaredConstructor(); c.isAccessible = true
            cur = c.newInstance()
            at.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }.set(null, cur)
            at.getDeclaredField("mSystemThread").apply { isAccessible = true }.setBoolean(cur, true)
        }
        return at.getMethod("getSystemContext").invoke(cur) as Context
    }

    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName() = "com.android.shell"
        override fun getOpPackageName() = "com.android.shell"
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").build()
        override fun getApplicationContext(): Context = this
    }
}

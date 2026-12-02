package com.tpj.millcar

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import rikka.shizuku.Shizuku

/** Kapcsolat a Shizuku-ban futó WazeHostService-szel (app oldal). */
object WazeHost {
    @Volatile var svc: IWazeHost? = null
        private set
    var onReady: (() -> Unit)? = null
    var onStateChange: (() -> Unit)? = null

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName("com.tpj.millcar", WazeHostService::class.java.name))
            .daemon(false)
            .processNameSuffix("wazehost")
            .debuggable(false)
            .version(3)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, b: IBinder?) {
            if (b != null && b.pingBinder()) {
                svc = IWazeHost.Stub.asInterface(b)
                App.I.ui.post { onReady?.invoke(); onStateChange?.invoke() }
            }
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            svc = null
            App.I.ui.post { onStateChange?.invoke() }
        }
    }

    fun state(): String = try {
        when {
            !Shizuku.pingBinder() -> "A Shizuku nem fut"
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> "Nincs Shizuku-engedély"
            svc == null -> "Kapcsolódás…"
            else -> "ok"
        }
    } catch (e: Throwable) { "Shizuku hiba: ${e.message}" }

    fun init() {
        Shizuku.addBinderReceivedListenerSticky { bind() }
        Shizuku.addRequestPermissionResultListener { _, r ->
            if (r == PackageManager.PERMISSION_GRANTED) bind()
            App.I.ui.post { onStateChange?.invoke() }
        }
    }

    fun requestPermission() {
        runCatching { if (Shizuku.pingBinder()) Shizuku.requestPermission(1) }
    }

    fun bind() {
        if (svc != null) return
        runCatching {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                Shizuku.bindUserService(args, conn)
            }
        }
        App.I.ui.post { onStateChange?.invoke() }
    }

    /** Megszünteti a virtuális kijelzőt és a szolgáltatást. */
    fun unbind() {
        runCatching { Shizuku.unbindUserService(args, conn, true) }
        svc = null
    }
}

package com.tpj.millcar

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.provider.ContactsContract
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {
    private lateinit var box: LinearLayout
    private lateinit var statusTv: TextView
    private lateinit var carTv: TextView
    private lateinit var shTv: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(16); setPadding(p, p, p, p)
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(box) })

        head("Megjelenés")
        val preview = add(LayoutPreview(this))
        slider("Zenepanel szélessége", 14, 45, (Layout.musicFrac * 100).toInt(), "%") { v ->
            preview.music = v / 100f; preview.invalidate(); App.I.setPref("music_frac", (v / 100f).toString())
        }
        slider("Alsó sáv magassága", 10, 32, (Layout.dockFrac * 100).toInt(), "%") { v ->
            preview.dock = v / 100f; preview.invalidate(); App.I.setPref("dock_frac", (v / 100f).toString())
        }
        slider("Waze és a keretben futó appok mérete", 45, 100, (Layout.appScale * 100).toInt(), "%") { v ->
            preview.scale = v / 100f; preview.invalidate(); App.I.setPref("app_scale", (v / 100f).toString())
        }

        slider("Hézag a blokkok között", 0, 24, Layout.gapDp, "") { v ->
            preview.gap = v; preview.invalidate(); App.I.setPref("gap_dp", v.toString())
        }
        add(button(animText()) {}.also { b -> b.setOnClickListener {
            val p = App.I.pref("anim_pulse", "1") == "1"; val r = App.I.pref("anim_run", "1") == "1"
            // sorrend: mindkettő → csak lüktetés → csak körbefutó → nincs
            val (np, nr) = when { p && r -> true to false; p -> false to true; r -> false to false; else -> true to true }
            App.I.setPref("anim_pulse", if (np) "1" else "0"); App.I.setPref("anim_run", if (nr) "1" else "0")
            b.text = animText()
        } })

        head("Lejátszási listák")
        add(label("Soronként egy lista neve, ahogy a zeneappban szerepel. A zenepanel Listák gombja ezeket mutatja.", 14f, DIM))
        val lists = add(EditText(this).apply {
            setText(App.I.pref("playlists")); setTextColor(FG); setHintTextColor(DIM)
            hint = "Reggeli út\nTéli\nKarácsony"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        })
        add(button("Listák mentése", bg = ACC) {
            App.I.setPref("playlists", lists.text.toString().trim())
            Toast.makeText(this, "Mentve", Toast.LENGTH_SHORT).show()
        })

        head("Kezdőoldal és telefon")
        add(button("Kezdőoldal appjai (kipipálás)") { pickHomeApps() })
        add(button("Kedvenc névjegyek (kipipálás)") { pickFavorites() })

        head("Autó Bluetooth")
        carTv = add(label("", 14f, DIM))
        add(button("Eszköz kiválasztása") { pickCar() })

        head("Waze a keretben (Shizuku)")
        shTv = add(label("", 14f, DIM))
        add(button("Shizuku engedély kérése") { WazeHost.requestPermission(); App.I.ui.postDelayed({ refresh() }, 800) })
        add(button("Shizuku megnyitása") {
            packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { startActivity(it) }
                ?: Toast.makeText(this, "A Shizuku nincs telepítve", Toast.LENGTH_LONG).show()
        })

        head("Kulcsok")
        val api = field("Claude API kulcs (sk-ant-…)", "api_key", true)
        val todo = field("Todoist API token", "todoist_token", true)
        val model = field("Modell", "model", false).apply { if (text.isEmpty()) setText(Agent.DEFAULT_MODEL) }
        add(button("Mentés", bg = ACC) {
            App.I.setPref("api_key", api.text.toString().trim())
            App.I.setPref("todoist_token", todo.text.toString().trim())
            App.I.setPref("model", model.text.toString().trim())
            Toast.makeText(this, "Mentve", Toast.LENGTH_SHORT).show()
        })

        head("Engedélyek")
        statusTv = add(label("", 14f, DIM))
        add(button("1. Alap engedélyek (BT, mikrofon, hely, névjegyek, hívás, hívásnapló)") {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.RECORD_AUDIO,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.READ_CONTACTS,
                Manifest.permission.CALL_PHONE, Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.ANSWER_PHONE_CALLS), 1)
        })
        add(button("2. Megjelenítés más appok felett (automatikus indításhoz)") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        add(button("3. Értesítés-hozzáférés (zene vezérléséhez)") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        add(button("4. Kisegítő szolgáltatás (telefonvezérlés)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        add(button("5. Alapértelmezett appok (asszisztens)") {
            startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        })
        add(button("Alkalmazásinfó (⋮ → Korlátozott beállítások engedélyezése)") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })

        head("Teszt")
        add(button("Gombteszt (transzmitter)") { startActivity(Intent(this, ButtonTestActivity::class.java)) })
        add(button("Hangparancs próba") { startActivity(Intent(this, VoiceActivity::class.java)) })
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val car = App.I.pref("car_name")
        carTv.text = if (car.isEmpty()) "Nincs kiválasztva" else "Kiválasztva: $car"
        val svcSt = runCatching { WazeHost.svc?.status() }.getOrNull()
        shTv.text = "Shizuku: ${WazeHost.state()}" + (if (svcSt != null) "\nKijelző: $svcSt" else "")
        fun ok(b: Boolean) = if (b) "✓" else "✗"
        fun perm(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        val nm = getSystemService(NotificationManager::class.java)
        statusTv.text = listOf(
            "${ok(perm(Manifest.permission.BLUETOOTH_CONNECT))} Bluetooth",
            "${ok(perm(Manifest.permission.RECORD_AUDIO))} Mikrofon",
            "${ok(perm(Manifest.permission.ACCESS_FINE_LOCATION))} Hely (sebesség)",
            "${ok(perm(Manifest.permission.READ_CONTACTS))} Névjegyek",
            "${ok(perm(Manifest.permission.READ_CALL_LOG))} Hívásnapló",
            "${ok(perm(Manifest.permission.ANSWER_PHONE_CALLS))} Hívás fogadása / bontása",
            "${ok(Settings.canDrawOverlays(this))} Más appok felett",
            "${ok(nm.isNotificationListenerAccessGranted(ComponentName(this, NotifListener::class.java)))} Értesítés-hozzáférés",
            "${ok(PhoneControlService.I != null)} Telefonvezérlés",
            "${ok(App.I.pref("api_key").isNotBlank())} Claude API kulcs",
            "${ok(App.I.pref("todoist_token").isNotBlank())} Todoist token",
        ).joinToString("\n")
    }

    private fun pickCar() {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 2); return
        }
        val devs = try {
            getSystemService(BluetoothManager::class.java).adapter?.bondedDevices?.toList() ?: emptyList()
        } catch (e: SecurityException) { emptyList() }
        if (devs.isEmpty()) { Toast.makeText(this, "Nincs párosított eszköz", Toast.LENGTH_LONG).show(); return }
        val names = devs.map { (try { it.name } catch (e: SecurityException) { null }) ?: it.address }
        AlertDialog.Builder(this).setTitle("Melyik az autó?")
            .setItems(names.toTypedArray()) { _, i ->
                App.I.setPref("car_mac", devs[i].address)
                App.I.setPref("car_name", names[i])
                refresh()
            }.show()
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) { refresh() }

    private fun animText(): String {
        val p = App.I.pref("anim_pulse", "1") == "1"; val r = App.I.pref("anim_run", "1") == "1"
        return "Izzás animáció: " + when { p && r -> "lüktetés + körbefutó fény"; p -> "csak lüktetés"; r -> "csak körbefutó fény"; else -> "kikapcsolva" }
    }

    private fun slider(title: String, min: Int, max: Int, value: Int, unit: String, onChange: (Int) -> Unit) {
        val tv = add(label("$title: $value$unit", 15f, DIM))
        add(SeekBar(this).apply {
            this.min = min; this.max = max; progress = value.coerceIn(min, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, v: Int, fromUser: Boolean) { tv.text = "$title: $v$unit"; onChange(v) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
    }

    private fun pickHomeApps() {
        val pm = packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
        val chosen = Home.apps(this).toMutableSet()
        AlertDialog.Builder(this).setTitle("Kezdőoldal appjai")
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(), apps.map { it.first in chosen }.toBooleanArray()) { _, i, on ->
                if (on) chosen.add(apps[i].first) else chosen.remove(apps[i].first)
            }
            .setPositiveButton("Mentés") { _, _ ->
                App.I.setPref("home_apps", apps.map { it.first }.filter { it in chosen }.joinToString(","))
            }
            .setNegativeButton("Mégse", null).show()
    }

    private fun pickFavorites() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 3); return
        }
        val list = mutableListOf<Pair<String, String>>()
        contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")?.use {
            while (it.moveToNext()) {
                val n = it.getString(0) ?: continue
                val num = it.getString(1) ?: continue
                if (list.none { e -> e.first == n }) list.add(n to num)
            }
        }
        if (list.isEmpty()) { Toast.makeText(this, "Nincs névjegy", Toast.LENGTH_LONG).show(); return }
        val chosen = CallMonitor.favorites().map { it.first }.toMutableSet()
        AlertDialog.Builder(this).setTitle("Kedvenc névjegyek")
            .setMultiChoiceItems(list.map { it.first }.toTypedArray(), list.map { it.first in chosen }.toBooleanArray()) { _, i, on ->
                if (on) chosen.add(list[i].first) else chosen.remove(list[i].first)
            }
            .setPositiveButton("Mentés") { _, _ ->
                App.I.setPref("fav_contacts", list.filter { it.first in chosen }.joinToString("\n") { "${it.first}\t${it.second}" })
            }
            .setNegativeButton("Mégse", null).show()
    }

    private fun head(s: String) { add(label(s, 20f).apply { setPadding(0, dp(18), 0, 0) }) }

    private fun field(hint: String, key: String, secret: Boolean): EditText = add(EditText(this).apply {
        this.hint = hint
        setText(App.I.pref(key))
        setTextColor(FG); setHintTextColor(DIM)
        isSingleLine = true
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_CLASS_TEXT
    })

    private fun <T : View> add(v: T): T {
        box.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(8) })
        return v
    }
}

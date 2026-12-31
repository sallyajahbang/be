package com.sally.macro

import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private var macro: IMacro? = null
    private var busy = false
    private val prefs by lazy { getSharedPreferences("boost", MODE_PRIVATE) }
    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, MacroService::class.java.name))
            .daemon(false).processNameSuffix("macro").version(6)
    }
    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName, b: IBinder) { macro = IMacro.Stub.asInterface(b); refresh() }
        override fun onServiceDisconnected(n: ComponentName) { macro = null; refresh() }
    }
    private val received = Shizuku.OnBinderReceivedListener { refresh() }
    private val dead = Shizuku.OnBinderDeadListener { runOnUiThread { finishAndRemoveTask() } }
    private val result = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    private val pick = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) try {
            contentResolver.openInputStream(uri)!!.use { i -> Skin.file(this).outputStream().use { i.copyTo(it) } }
            applySkin()
        } catch (e: Exception) { toast("Cannot open image") }
    }
    private val pickConfig = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) try {
            val text = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            require(org.json.JSONArray(org.json.JSONObject(text).getString("data")).length() > 0)
            val dir = java.io.File(filesDir, "configs").apply { mkdirs() }
            java.io.File(dir, "Import ${System.currentTimeMillis() / 1000}.json").writeText(text)
            toast("Imported. Load it from Configs")
        } catch (e: Exception) { toast("Invalid config file") }
    }
    private lateinit var page: ScrollView

    private fun applySkin() { page.background = Skin.of(this, 0f) }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40) }
        page = ScrollView(this).apply { fitsSystemWindows = true; addView(root) }
        setContentView(page)
        applySkin()
        if (s == null && intent.getBooleanExtra("import", false)) pickConfig.launch("*/*")
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(result)
    }

    override fun onResume() { super.onResume(); refresh() }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(received)
        Shizuku.removeBinderDeadListener(dead)
        Shizuku.removeRequestPermissionResultListener(result)
        if (macro != null && Shizuku.pingBinder()) Shizuku.unbindUserService(args, conn, false)
        super.onDestroy()
    }

    private fun card(title: String): LinearLayout {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 32, 40, 32) }
        root.addView(MaterialCardView(this).apply { setCardBackgroundColor(0xCC1E2024.toInt()); addView(body) },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 24 })
        body.addView(TextView(this).apply { text = title; textSize = 20f })
        return body
    }

    private fun LinearLayout.button(label: String, icon: Int, on: Boolean = true, action: () -> Unit) =
        addView(MaterialButton(context).apply {
            text = label; setIconResource(icon); isEnabled = on; setOnClickListener { action() }
        }, LinearLayout.LayoutParams(-1, -2))

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    // perintah shell tidak boleh jalan di main thread
    private fun work(job: (IMacro) -> String) {
        val m = macro ?: return toast("Shizuku not connected")
        busy = true; refresh()
        thread {
            val msg = try { job(m) } catch (e: Exception) { "Failed: ${e.message}" }
            runOnUiThread { busy = false; toast(msg); refresh() }
        }
    }

    private fun report(failed: Int, ok: String) = if (failed == 0) ok else "$failed commands failed"

    private fun refresh() {
        val overlay = Settings.canDrawOverlays(this)
        val running = Shizuku.pingBinder()
        val allowed = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        if (allowed && macro == null) Shizuku.bindUserService(args, conn)
        root.removeAllViews()

        card("Panel").apply {
            if (!overlay) button("Allow overlay", R.drawable.ic_tune) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            if (!running) addView(TextView(context).apply { text = "Start Shizuku first" })
            else if (!allowed) button("Allow Shizuku", R.drawable.ic_check) { Shizuku.requestPermission(1) }
            button("Open panel", R.drawable.ic_play, overlay && allowed) {
                startForegroundService(Intent(context, OverlayService::class.java))
                moveTaskToBack(true)
            }
            button("Close panel", R.drawable.ic_close) { stopService(Intent(context, OverlayService::class.java)) }
        }

        card("Look").apply {
            button("Background", R.drawable.ic_add) { pick.launch("image/*") }
            button("Remove background", R.drawable.ic_delete, Skin.file(context).exists()) {
                Skin.file(context).delete(); applySkin(); refresh()
            }
        }

        card("Configs").apply {
            button("Import .json", R.drawable.ic_add) { pickConfig.launch("*/*") }
        }

        card("Game mode").apply {
            val on = Boost.isOn(prefs)
            for ((key, label) in Boost.options) addView(MaterialSwitch(context).apply {
                text = label; isChecked = prefs.getBoolean(key, true); isEnabled = !on && !busy
                setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean(key, c).apply() }
            })
            button(if (on) "Turn off" else "Turn on", R.drawable.ic_bolt, macro != null && !busy) {
                @Suppress("DEPRECATION")
                val hz = windowManager.defaultDisplay.supportedModes.maxOf { it.refreshRate }.toInt()
                work { m ->
                    if (on) report(Boost.disable(m, prefs), "Settings restored")
                    else report(Boost.enable(m, prefs, hz), "Game mode on")
                }
            }
        }

        card("Close apps").apply {
            button("Choose apps", R.drawable.ic_add) { pickApps() }
            val picked = prefs.getStringSet("apps", emptySet())!!.toList()
            button("Close ${picked.size}", R.drawable.ic_stop, picked.isNotEmpty() && macro != null && !busy) {
                work { m ->
                    report(picked.count { m.shell(arrayOf("am", "force-stop", it)).startsWith("ERR:") },
                        "Apps closed")
                }
            }
        }
    }

    private fun pickApps() {
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(main, 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .filter { it.first != packageName && it.first != "moe.shizuku.privileged.api" }
            .distinctBy { it.first }.sortedBy { it.second.lowercase() }
        val set = prefs.getStringSet("apps", emptySet())!!.toMutableSet()
        MaterialAlertDialogBuilder(this).setTitle("Apps to close")
            .setBackground(Skin.of(this, 48f))
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(),
                BooleanArray(apps.size) { apps[it].first in set }) { _, i, c ->
                if (c) set.add(apps[i].first) else set.remove(apps[i].first)
            }
            .setPositiveButton("Save") { _, _ -> prefs.edit().putStringSet("apps", set).apply(); refresh() }
            .setNegativeButton("Cancel", null).show()
    }
}

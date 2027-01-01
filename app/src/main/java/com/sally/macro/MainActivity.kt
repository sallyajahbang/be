package com.sally.macro

import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import rikka.shizuku.Shizuku

// launcher landscape: daftar game di tengah, tombol Play di bawahnya
class MainActivity : AppCompatActivity() {
    private lateinit var page: LinearLayout
    private var selected: String? = null
    private val prefs by lazy { getSharedPreferences("games", MODE_PRIVATE) }
    private val received = Shizuku.OnBinderReceivedListener { render() }
    private val dead = Shizuku.OnBinderDeadListener { runOnUiThread { finishAndRemoveTask() } }
    private val result = Shizuku.OnRequestPermissionResultListener { _, _ -> render() }

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) try {
            contentResolver.openInputStream(uri)!!.use { i -> Skin.file(this).outputStream().use { i.copyTo(it) } }
            render()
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

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; setPadding(dp(24), dp(12), dp(24), dp(12))
        }
        setContentView(page)
        if (s == null && intent.getBooleanExtra("import", false)) pickConfig.launch("*/*")
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(result)
    }

    override fun onResume() { super.onResume(); render() }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(received)
        Shizuku.removeBinderDeadListener(dead)
        Shizuku.removeRequestPermissionResultListener(result)
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun games() = prefs.getStringSet("list", emptySet())!!
    private fun label(pkg: String) =
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()

    private fun button(label: String, icon: Int, act: () -> Unit) = MaterialButton(this).apply {
        text = label; setIconResource(icon); setOnClickListener { act() }
    }

    private fun render() {
        page.background = Skin.of(this, 0f)
        page.removeAllViews()
        val overlay = Settings.canDrawOverlays(this)
        val running = Shizuku.pingBinder()
        val allowed = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply { text = "Sally Turbo"; textSize = 22f },
            LinearLayout.LayoutParams(0, -2, 1f))
        fun chip(v: View) = top.addView(v, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        if (!overlay) chip(button("Allow overlay", R.drawable.ic_tune) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        if (!allowed) chip(button(if (running) "Allow Shizuku" else "Start Shizuku first", R.drawable.ic_bolt) {
            if (Shizuku.pingBinder()) Shizuku.requestPermission(1) else render()
        })
        chip(button("Background", R.drawable.ic_eye) { pickImage.launch("image/*") })
        chip(button("Import", R.drawable.ic_save) { pickConfig.launch("*/*") })
        page.addView(top)

        val installed = games().filter { packageManager.getLaunchIntentForPackage(it) != null }.sorted()
        if (selected !in installed) selected = prefs.getString("last", null).takeIf { it in installed } ?: installed.firstOrNull()

        val row = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(dp(24), 0, dp(24), 0) }
        fun slot(image: android.graphics.drawable.Drawable, name: String, big: Boolean, act: () -> Unit) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setOnClickListener { act() }
            }
            val size = dp(if (big) 112 else 68)
            val icon = ImageView(this).apply { setImageDrawable(image) }
            col.addView(icon, LinearLayout.LayoutParams(size, size))
            col.addView(TextView(this).apply { text = name; gravity = Gravity.CENTER; maxLines = 1 },
                LinearLayout.LayoutParams(size, -2))
            row.addView(col, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(16), 0, dp(16), 0) })
            if (big) { icon.scaleX = 0.7f; icon.scaleY = 0.7f; icon.animate().scaleX(1f).scaleY(1f).setDuration(250).start() }
        }
        installed.forEach { pkg ->
            slot(packageManager.getApplicationIcon(pkg), label(pkg), pkg == selected) {
                selected = pkg; prefs.edit().putString("last", pkg).apply(); render()
            }
        }
        slot(getDrawable(R.drawable.ic_add)!!, "Add game", installed.isEmpty()) { pickGames() }
        page.addView(HorizontalScrollView(this).apply { isFillViewport = true; addView(row) },
            LinearLayout.LayoutParams(-1, 0, 1f))

        val play = button("PLAY", R.drawable.ic_play) { selected?.let { play(it) } }.apply {
            isEnabled = selected != null && overlay && allowed; textSize = 18f; cornerRadius = dp(28)
        }
        page.addView(play, LinearLayout.LayoutParams(dp(240), dp(56)).apply { gravity = Gravity.CENTER_HORIZONTAL })
    }

    private fun play(pkg: String) {
        prefs.edit().putString("last", pkg).apply()
        startForegroundService(Intent(this, OverlayService::class.java))
        packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
    }

    private fun pickGames() {
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(main, 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .filter { it.first != packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
        val set = games().toMutableSet()
        MaterialAlertDialogBuilder(this).setTitle("Add games")
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(),
                BooleanArray(apps.size) { apps[it].first in set }) { _, i, on ->
                if (on) set.add(apps[i].first) else set.remove(apps[i].first)
            }
            .setPositiveButton("Save") { _, _ -> prefs.edit().putStringSet("list", set).apply(); render() }
            .setNegativeButton("Cancel", null).show()
    }
}

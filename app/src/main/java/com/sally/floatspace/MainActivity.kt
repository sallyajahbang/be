package com.sally.floatspace

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.*
import android.widget.*
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    val d = resources.displayMetrics.density
    fun dp(v: Int) = (v * d).toInt()
    val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
    val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val apps = packageManager.queryIntentActivities(query, 0)
      .filter { it.activityInfo.packageName != packageName }
      .sortedBy { it.loadLabel(packageManager).toString().lowercase() }
    fun key(i: Int) = apps[i].activityInfo.let { "${it.packageName}/${it.name}" }
    fun side() = prefs.getStringSet("side", emptySet())!!.toMutableSet()

    val list = ListView(this)
    list.divider = null
    list.adapter = object : BaseAdapter() {
      override fun getCount() = apps.size
      override fun getItem(i: Int) = apps[i]
      override fun getItemId(i: Int) = i.toLong()
      override fun getView(i: Int, old: View?, parent: ViewGroup): View {
        val row = LinearLayout(this@MainActivity)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(20), dp(10), dp(8), dp(10))
        val icon = ImageView(this@MainActivity)
        icon.setImageDrawable(apps[i].loadIcon(packageManager))
        row.addView(icon, LinearLayout.LayoutParams(dp(40), dp(40)))
        val name = TextView(this@MainActivity)
        name.text = apps[i].loadLabel(packageManager); name.textSize = 16f; name.setTextColor(Color.WHITE)
        name.setPadding(dp(16), 0, 0, 0)
        row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        val star = TextView(this@MainActivity)
        star.text = if (key(i) in side()) "★" else "☆"
        star.textSize = 22f; star.setTextColor(Color.rgb(139, 124, 246)); star.setPadding(dp(16), dp(8), dp(16), dp(8))
        star.setOnClickListener {
          val s = side()
          if (!s.remove(key(i))) s.add(key(i))
          prefs.edit().putStringSet("side", s).apply()
          notifyDataSetChanged()
        }
        row.addView(star)
        row.setOnClickListener { open(key(i)) }
        return row
      }
    }

    val title = TextView(this)
    title.text = "FloatSpace"; title.textSize = 28f; title.setTextColor(Color.WHITE)
    title.setPadding(dp(20), dp(24), dp(20), dp(4))
    val hint = TextView(this)
    hint.text = "☆ menambahkan aplikasi ke sidebar"; hint.setTextColor(Color.GRAY)
    hint.setPadding(dp(20), 0, dp(20), dp(8))
    val start = Button(this)
    start.text = "Aktifkan sidebar"
    start.setOnClickListener { open(null) }
    val root = LinearLayout(this)
    root.orientation = LinearLayout.VERTICAL
    root.fitsSystemWindows = true
    root.addView(title); root.addView(hint); root.addView(start)
    root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
    setContentView(root)
  }

  private fun open(component: String?) {
    if (!Settings.canDrawOverlays(this)) {
      startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    } else if (!Shizuku.pingBinder()) {
      Toast.makeText(this, "Shizuku belum jalan", Toast.LENGTH_LONG).show()
    } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
      Shizuku.requestPermission(1)
    } else {
      startForegroundService(Intent(this, FloatService::class.java).putExtra("component", component))
    }
  }
}

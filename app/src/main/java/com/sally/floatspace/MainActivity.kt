package com.sally.floatspace

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val apps = packageManager.queryIntentActivities(query, 0)
      .filter { it.activityInfo.packageName != packageName }
      .sortedBy { it.loadLabel(packageManager).toString().lowercase() }
    val list = ListView(this)
    list.fitsSystemWindows = true
    list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1,
      apps.map { it.loadLabel(packageManager).toString() })
    list.setOnItemClickListener { _, _, i, _ ->
      val a = apps[i].activityInfo
      open("${a.packageName}/${a.name}")
    }
    setContentView(list)
  }

  private fun open(component: String) {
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

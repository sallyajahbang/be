package com.sally.feather

import android.content.Context

object Prefs {
    private const val NAME = "feather_prefs"
    private const val KEY_HOME = "homepage"

    const val DEFAULT_HOME = "https://www.google.com/"
    const val SEARCH_BASE = "https://www.google.com/search?q="

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun homepage(ctx: Context): String =
        prefs(ctx).getString(KEY_HOME, DEFAULT_HOME) ?: DEFAULT_HOME

    fun setHomepage(ctx: Context, url: String) {
        prefs(ctx).edit().putString(KEY_HOME, url).apply()
    }
}

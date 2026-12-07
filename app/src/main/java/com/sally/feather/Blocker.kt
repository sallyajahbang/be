package com.sally.feather

object Blocker {
    init { System.loadLibrary("feather") }

    external fun nativeIsBlocked(host: String): Boolean

    fun isBlocked(host: String): Boolean = host.isNotEmpty() && nativeIsBlocked(host)
}

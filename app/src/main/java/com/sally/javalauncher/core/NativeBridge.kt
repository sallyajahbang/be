package com.sally.javalauncher.core

/**
 * Jembatan ke kode native (lihat src/main/cpp/native-lib.cpp).
 *
 * Status sekarang: cuma stub. Tahap selanjutnya yang akan masuk ke sini:
 *  - initJvm(): load & start JVM Android (JRE ARM build) via JNI
 *  - launchGame(versionId, account, jvmArgs): siapkan classpath + natives lalu
 *    panggil main class Minecraft
 *  - bind render surface ke translation layer OpenGL/Vulkan
 */
object NativeBridge {
    init {
        System.loadLibrary("sallynative")
    }

    external fun getEngineStatus(): String
}

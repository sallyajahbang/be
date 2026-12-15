#include <jni.h>
#include <string>
#include <android/log.h>

#define LOG_TAG "SallyNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

// Stub awal. Fungsi-fungsi di sini nantinya jadi jembatan ke:
//   1. JVM Android (menjalankan libjvm.so / libjli.so dari build JRE ARM)
//   2. Translation layer render (OpenGL ES <-> apa yang dipakai LWJGL)
// Belum ada logic JVM/render sungguhan — cuma placeholder supaya pipeline
// CMake + JNI sudah tersambung dan bisa di-build dari sekarang.

extern "C"
JNIEXPORT jstring JNICALL
Java_com_sally_javalauncher_core_NativeBridge_getEngineStatus(
        JNIEnv *env,
        jobject /* this */) {
    LOGI("getEngineStatus() dipanggil dari Kotlin");
    std::string status = "native bridge ok (JVM/render belum diimplementasi)";
    return env->NewStringUTF(status.c_str());
}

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

// STUB. Belum menjalankan JVM sungguhan — cuma log argumen yang diterima
// supaya pipeline Kotlin -> JNI bisa dicek lengkap dari sekarang.
//
// Supaya ini benar jalan, native layer butuh JRE yang sudah di-compile buat
// Android (arm64-v8a/armeabi-v7a) dan dimuat di sini via JNI_CreateJavaVM
// (atau setara) dari libjvm.so/libjli.so, lalu panggil mainClass dengan
// classpath & argumen di bawah. Itu bukan sesuatu yang bisa ditulis dari nol
// di titik ini — proyek sejenis (Zalith/PojavLauncher) pakai build JRE
// custom yang sudah teruji untuk bagian ini.
extern "C"
JNIEXPORT jint JNICALL
Java_com_sally_javalauncher_core_NativeBridge_launchGame(
        JNIEnv *env,
        jobject /* this */,
        jobjectArray jvmArgs,
        jobjectArray gameArgs,
        jstring mainClass) {

    const char *mainClassChars = env->GetStringUTFChars(mainClass, nullptr);
    LOGI("launchGame() dipanggil, mainClass=%s", mainClassChars);
    env->ReleaseStringUTFChars(mainClass, mainClassChars);

    jsize jvmArgCount = env->GetArrayLength(jvmArgs);
    for (jsize i = 0; i < jvmArgCount; i++) {
        auto arg = (jstring) env->GetObjectArrayElement(jvmArgs, i);
        const char *argChars = env->GetStringUTFChars(arg, nullptr);
        LOGI("  jvmArg[%d] = %s", i, argChars);
        env->ReleaseStringUTFChars(arg, argChars);
        env->DeleteLocalRef(arg);
    }

    jsize gameArgCount = env->GetArrayLength(gameArgs);
    for (jsize i = 0; i < gameArgCount; i++) {
        auto arg = (jstring) env->GetObjectArrayElement(gameArgs, i);
        const char *argChars = env->GetStringUTFChars(arg, nullptr);
        LOGI("  gameArg[%d] = %s", i, argChars);
        env->ReleaseStringUTFChars(arg, argChars);
        env->DeleteLocalRef(arg);
    }

    return -1; // belum diimplementasikan
}

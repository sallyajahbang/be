#include <jni.h>
#include <android/log.h>

#define LOG_TAG "ScratchJVM"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

// STUB IMPLEMENTATIONS ONLY.
//
// These satisfy the JNI signatures declared in
// com/sally/scratchlauncher/core/jvm/JvmBridge.kt so the app compiles and
// runs end-to-end (UI, version list, navigation) today.
//
// nativeLaunch does not actually start a JVM. To make it real, this file
// needs to:
//   1. Embed or spawn a JRE built for Android arm64
//   2. Set up the classpath / main-class / args the same way the desktop
//      Minecraft launcher does
//   3. Ensure LWJGL's native calls route through a GLES translation layer
//      (GL4ES / ANGLE / Zink) instead of desktop OpenGL
//
// Each of those is substantial native-porting work in its own right.

extern "C" JNIEXPORT jint JNICALL
Java_com_sally_scratchlauncher_core_jvm_JvmBridge_nativeLaunch(
        JNIEnv *env, jobject /* this */,
        jstring javaHome, jstring classpath, jstring mainClass,
        jobjectArray jvmArgs, jobjectArray gameArgs) {
    LOGI("nativeLaunch called - no JVM backend implemented yet");
    return -1; // not implemented
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_sally_scratchlauncher_core_jvm_JvmBridge_isRunning(
        JNIEnv *env, jobject /* this */) {
    return JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_sally_scratchlauncher_core_jvm_JvmBridge_requestStop(
        JNIEnv *env, jobject /* this */) {
    LOGI("requestStop called - no-op, nothing running");
}

#include <android/bitmap.h>
#include <jni.h>

#include <new>

#include "box_blur.h"

extern "C" JNIEXPORT jboolean JNICALL
Java_com_sally_glass_NativeBlur_nativeBlur(JNIEnv* env, jobject, jobject bitmap, jint radius) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return JNI_FALSE;

    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;

    jboolean ok = JNI_TRUE;
    try {
        sallyglass::boxBlur(static_cast<uint32_t*>(pixels), static_cast<int>(info.width),
                            static_cast<int>(info.height), static_cast<int>(info.stride / 4), radius);
    } catch (const std::bad_alloc&) {
        ok = JNI_FALSE;
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return ok;
}

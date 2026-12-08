#include <jni.h>
#include <android/bitmap.h>
#include "glass_remap.h"

extern "C" JNIEXPORT void JNICALL
Java_com_example_liquidglass_NativeGlass_apply(JNIEnv* env, jobject, jobject src, jobject dst,
                                               jfloat radius, jfloat bezel, jfloat strength, jfloat line) {
    AndroidBitmapInfo si, di;
    if (AndroidBitmap_getInfo(env, src, &si) != ANDROID_BITMAP_RESULT_SUCCESS) return;
    if (AndroidBitmap_getInfo(env, dst, &di) != ANDROID_BITMAP_RESULT_SUCCESS) return;
    if (si.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || di.format != si.format) return;
    if (si.width != di.width || si.height != di.height) return;
    void* in = nullptr;
    void* out = nullptr;
    if (AndroidBitmap_lockPixels(env, src, &in) != ANDROID_BITMAP_RESULT_SUCCESS) return;
    if (AndroidBitmap_lockPixels(env, dst, &out) == ANDROID_BITMAP_RESULT_SUCCESS) {
        glassRemap(static_cast<const uint8_t*>(in), (int) si.stride, static_cast<uint8_t*>(out),
                   (int) di.stride, (int) si.width, (int) si.height, radius, bezel, strength, line);
        AndroidBitmap_unlockPixels(env, dst);
    }
    AndroidBitmap_unlockPixels(env, src);
}

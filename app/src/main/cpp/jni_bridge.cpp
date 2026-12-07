#include <jni.h>
#include <android/bitmap.h>
#include "glass_renderer.h"

#define JNI_FN(ret, name) extern "C" JNIEXPORT ret JNICALL \
    Java_com_example_liquidglass_NativeGlass_##name

static GlassRenderer* ptr(jlong h) { return reinterpret_cast<GlassRenderer*>(h); }

JNI_FN(jlong, create)(JNIEnv*, jobject) {
    auto* r = new GlassRenderer();
    if (!r->init()) { delete r; return 0; }
    return reinterpret_cast<jlong>(r);
}

// Objek GL ikut hilang bersama EGL context, jadi cukup bebaskan memori C++.
JNI_FN(void, destroy)(JNIEnv*, jobject, jlong h) { delete ptr(h); }

JNI_FN(void, resize)(JNIEnv*, jobject, jlong h, jint w, jint height) {
    if (h) ptr(h)->resize(w, height);
}

JNI_FN(void, setBackground)(JNIEnv* env, jobject, jlong h, jobject bitmap) {
    if (!h) return;
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return;
    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return;
    ptr(h)->setBackground(pixels, (int) info.width, (int) info.height, (int) info.stride);
    AndroidBitmap_unlockPixels(env, bitmap);
}

JNI_FN(void, draw)(JNIEnv*, jobject, jlong h, jfloat cx, jfloat cy, jfloat hw, jfloat hh,
                   jfloat radius, jfloat bezel, jfloat strength, jfloat chroma,
                   jfloat tint, jfloat dim) {
    if (h) ptr(h)->draw({cx, cy, hw, hh, radius, bezel, strength, chroma, tint, dim});
}

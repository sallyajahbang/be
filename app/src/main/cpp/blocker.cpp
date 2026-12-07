#include <jni.h>
#include <string>
#include <unordered_set>

namespace {
// Daftar awal. Nanti bisa dimuat dari file blocklist.
const std::unordered_set<std::string> kBlocked = {
    "doubleclick.net",
    "googlesyndication.com",
    "adservice.google.com",
};
}

// Cek host beserta parent domain-nya: "ads.doubleclick.net" ikut terblokir.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_sally_feather_Blocker_nativeIsBlocked(JNIEnv* env, jobject, jstring jhost) {
    const char* chars = env->GetStringUTFChars(jhost, nullptr);
    std::string host(chars);
    env->ReleaseStringUTFChars(jhost, chars);

    size_t start = 0;
    while (true) {
        if (kBlocked.count(host.substr(start))) return JNI_TRUE;
        size_t dot = host.find('.', start);
        if (dot == std::string::npos) return JNI_FALSE;
        start = dot + 1;
    }
}

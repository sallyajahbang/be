#include <jni.h>
#include <string>
#include <vector>

// Simbol ini di-export libnode.so (lihat nm: _ZN4node5StartEiPPc)
namespace node {
int Start(int argc, char* argv[]);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_sally_waclient_NodeEngine_startNode(JNIEnv* env, jobject /* thiz */, jobjectArray jargs) {
    jsize count = env->GetArrayLength(jargs);

    // Salin argumen ke std::string agar pointer-nya tetap valid selama Node berjalan
    std::vector<std::string> store;
    store.reserve(count);
    for (jsize i = 0; i < count; i++) {
        auto jstr = (jstring) env->GetObjectArrayElement(jargs, i);
        const char* c = env->GetStringUTFChars(jstr, nullptr);
        store.emplace_back(c);
        env->ReleaseStringUTFChars(jstr, c);
        env->DeleteLocalRef(jstr);
    }

    std::vector<char*> argv;
    argv.reserve(count + 1);
    for (auto& s : store) argv.push_back(s.data());
    argv.push_back(nullptr);

    // Blocking: kembali hanya saat proses Node berhenti
    return node::Start(static_cast<int>(count), argv.data());
}

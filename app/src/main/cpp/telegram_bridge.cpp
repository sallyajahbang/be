#include <jni.h>
#include <cstring>
#include <string>
#include <td/telegram/td_json_client.h>

// Data dikirim sebagai byte UTF-8 (bukan jstring), karena NewStringUTF
// tidak aman untuk karakter di luar BMP seperti emoji.

static std::string toStdString(JNIEnv *env, jbyteArray arr) {
    jsize len = env->GetArrayLength(arr);
    std::string s(static_cast<size_t>(len), '\0');
    if (len > 0) {
        env->GetByteArrayRegion(arr, 0, len, reinterpret_cast<jbyte *>(&s[0]));
    }
    return s;
}

static jbyteArray toJavaBytes(JNIEnv *env, const char *data) {
    if (data == nullptr) return nullptr;
    jsize len = static_cast<jsize>(strlen(data));
    jbyteArray arr = env->NewByteArray(len);
    env->SetByteArrayRegion(arr, 0, len, reinterpret_cast<const jbyte *>(data));
    return arr;
}

extern "C" {

JNIEXPORT jint JNICALL
Java_com_contoh_tgclient_TdNative_nativeCreateClient(JNIEnv *, jclass) {
    return td_create_client_id();
}

JNIEXPORT void JNICALL
Java_com_contoh_tgclient_TdNative_nativeSend(JNIEnv *env, jclass,
                                             jint clientId, jbyteArray json) {
    std::string req = toStdString(env, json);
    td_send(clientId, req.c_str());
}

// Mengembalikan null jika tidak ada event dalam timeout (detik).
JNIEXPORT jbyteArray JNICALL
Java_com_contoh_tgclient_TdNative_nativeReceive(JNIEnv *env, jclass,
                                                jdouble timeout) {
    // Pointer dari td_receive hanya valid sampai panggilan berikutnya,
    // jadi langsung disalin ke jbyteArray.
    const char *res = td_receive(timeout);
    return toJavaBytes(env, res);
}

JNIEXPORT jbyteArray JNICALL
Java_com_contoh_tgclient_TdNative_nativeExecute(JNIEnv *env, jclass,
                                                jbyteArray json) {
    std::string req = toStdString(env, json);
    const char *res = td_execute(req.c_str());
    return toJavaBytes(env, res);
}

}

#include <jni.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <signal.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#include <unwind.h>
#include <string>
#include <vector>

// Simbol ini di-export libnode.so (lihat nm: _ZN4node5StartEiPPc)
namespace node {
int Start(int argc, char* argv[]);
}

static char g_crash_path[512] = {0};
static char g_altstack[65536];

// Dipanggil saat unwinding: tulis alamat PC dan nama library/simbolnya
static _Unwind_Reason_Code unwind_cb(struct _Unwind_Context* ctx, void* arg) {
    uintptr_t pc = _Unwind_GetIP(ctx);
    if (!pc) return _URC_END_OF_STACK;
    int fd = *static_cast<int*>(arg);
    char line[512];
    Dl_info info;
    int n;
    if (dladdr(reinterpret_cast<void*>(pc), &info) && info.dli_fname) {
        n = snprintf(line, sizeof(line), "  pc=%p %s sym=%s\n",
                     reinterpret_cast<void*>(pc), info.dli_fname,
                     info.dli_sname ? info.dli_sname : "?");
    } else {
        n = snprintf(line, sizeof(line), "  pc=%p\n", reinterpret_cast<void*>(pc));
    }
    if (n > 0) write(fd, line, static_cast<size_t>(n));
    return _URC_NO_REASON;
}

static void crash_handler(int sig, siginfo_t* si, void* /* uc */) {
    int fd = open(g_crash_path, O_WRONLY | O_CREAT | O_APPEND, 0644);
    if (fd >= 0) {
        char buf[256];
        int n = snprintf(buf, sizeof(buf), "=== native signal %d addr=%p\n",
                         sig, si ? si->si_addr : nullptr);
        if (n > 0) write(fd, buf, static_cast<size_t>(n));
        _Unwind_Backtrace(unwind_cb, &fd);
        close(fd);
    }
    // Kembalikan handler default lalu raise ulang supaya proses tetap mati seperti biasa
    signal(sig, SIG_DFL);
    raise(sig);
}

static void install_crash_handler(const char* path) {
    strncpy(g_crash_path, path, sizeof(g_crash_path) - 1);

    // Alternate stack supaya handler tetap jalan saat stack overflow
    stack_t ss;
    ss.ss_sp = g_altstack;
    ss.ss_size = sizeof(g_altstack);
    ss.ss_flags = 0;
    sigaltstack(&ss, nullptr);

    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = crash_handler;
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    sigemptyset(&sa.sa_mask);

    sigaction(SIGSEGV, &sa, nullptr);
    sigaction(SIGABRT, &sa, nullptr);
    sigaction(SIGBUS, &sa, nullptr);
    sigaction(SIGILL, &sa, nullptr);
    sigaction(SIGFPE, &sa, nullptr);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_sally_waclient_NodeEngine_startNode(JNIEnv* env, jobject /* thiz */,
                                             jobjectArray jargs, jstring jcrashPath) {
    // Jalankan di thread yang sama dengan node::Start (sigaltstack bersifat per-thread)
    const char* cpath = env->GetStringUTFChars(jcrashPath, nullptr);
    install_crash_handler(cpath);
    env->ReleaseStringUTFChars(jcrashPath, cpath);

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

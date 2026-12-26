// Sovereign Power Menu — Zygisk module: Sovereign's own System UI hook.
//
// Loaded by Magisk's Zygisk into app processes; it acts only in System UI. There it
// loads a small Java helper (classes.dex, FoxgateHook) that puts the Foxgate in front
// of Android's power menu. No ART method hooking, no LSPlant/ShadowHook/LSPosed: the
// helper only swaps one object inside System UI for a wrapper, using plain Java
// reflection, so a mismatch on another ROM means "stock menu", not a crash.
//
// Files (in the module's own dir, read through Zygisk's module-dir fd while we still
// have zygote's rights, in preAppSpecialize):
//   classes.dex   the helper
//   target        optional: the activity to open, "pkg/class"; default Sovereign's
// Crash guard, in /data/adb/sovereign/powermenu (Magisk labels the module dir read-only
// for zygote, so the guard can't write there):
//   sysui_starts  when System UI starts the 4th time inside 5 minutes, the hook stays
//   tripped       out (and writes 'tripped') until Sovereign clears it.

#include <android/log.h>
#include <jni.h>
#include <fcntl.h>
#include <unistd.h>
#include <sys/stat.h>
#include <ctime>
#include <cstring>
#include <string>
#include <vector>

#include "zygisk.hpp"

#define LOG_TAG "SovereignPowerMenu"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

using zygisk::Api;
using zygisk::AppSpecializeArgs;

namespace {

constexpr char SYSTEMUI[] = "com.android.systemui";
constexpr char DEFAULT_TARGET[] = "com.sovereign.app/com.sovereign.app.PowerMenuActivity";
constexpr char GUARD_DIR[] = "/data/adb/sovereign/powermenu";
constexpr char HOOK_CLASS[] = "com.sovereign.powermenu.FoxgateHook";
constexpr int GUARD_STARTS = 3;        // earlier starts tolerated inside the window
constexpr long GUARD_WINDOW = 300;     // seconds

bool readAll(int dirfd, const char *name, std::vector<char> &out) {
    int fd = openat(dirfd, name, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    char buf[1 << 16];
    ssize_t n;
    out.clear();
    while ((n = read(fd, buf, sizeof(buf))) > 0) out.insert(out.end(), buf, buf + n);
    close(fd);
    return n == 0;
}

bool writeAll(int dirfd, const char *name, const std::string &s) {
    int fd = openat(dirfd, name, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
    if (fd < 0) return false;
    bool ok = write(fd, s.data(), s.size()) == (ssize_t)s.size();
    close(fd);
    return ok;
}

bool exists(int dirfd, const char *name) {
    struct stat st{};
    return fstatat(dirfd, name, &st, 0) == 0;
}

// Records this System UI start; false when System UI keeps restarting (the guard trips).
bool guardAllows(int dirfd) {
    if (exists(dirfd, "tripped")) return false;
    long now = (long)time(nullptr);
    std::vector<char> raw;
    std::vector<long> recent;
    if (readAll(dirfd, "sysui_starts", raw)) {
        std::string s(raw.begin(), raw.end());
        size_t pos = 0;
        while (pos < s.size()) {
            size_t nl = s.find('\n', pos);
            std::string line = s.substr(pos, nl == std::string::npos ? std::string::npos : nl - pos);
            long t = atol(line.c_str());
            if (t > 0 && now - t >= 0 && now - t < GUARD_WINDOW) recent.push_back(t);
            if (nl == std::string::npos) break;
            pos = nl + 1;
        }
    }
    if ((int)recent.size() >= GUARD_STARTS) {
        writeAll(dirfd, "tripped", std::to_string(now) + "\n");
        LOGW("System UI restarted %zu times in %lds: staying out until Sovereign re-arms",
             recent.size() + 1, GUARD_WINDOW);
        return false;
    }
    recent.push_back(now);
    std::string out;
    for (long t : recent) out += std::to_string(t) + "\n";
    writeAll(dirfd, "sysui_starts", out);
    return true;
}

// Hidden-API exemption for our helper (System UI is platform-signed, so this is
// normally a no-op; it keeps a ROM that signs System UI differently working).
void exemptHiddenApis(JNIEnv *env) {
    jclass vmr = env->FindClass("dalvik/system/VMRuntime");
    if (!vmr) { env->ExceptionClear(); return; }
    jmethodID getRt = env->GetStaticMethodID(vmr, "getRuntime", "()Ldalvik/system/VMRuntime;");
    jmethodID setEx = env->GetMethodID(vmr, "setHiddenApiExemptions", "([Ljava/lang/String;)V");
    if (!getRt || !setEx) { env->ExceptionClear(); return; }
    jobject rt = env->CallStaticObjectMethod(vmr, getRt);
    jobjectArray arr = env->NewObjectArray(1, env->FindClass("java/lang/String"), env->NewStringUTF("L"));
    if (rt && arr) env->CallVoidMethod(rt, setEx, arr);
    env->ExceptionClear();
}

void startHook(JNIEnv *env, std::vector<char> &dex, const std::string &target) {
    exemptHiddenApis(env);
    jobject bb = env->NewDirectByteBuffer(dex.data(), (jlong)dex.size());
    jclass clCls = env->FindClass("java/lang/ClassLoader");
    jmethodID sysCl = env->GetStaticMethodID(clCls, "getSystemClassLoader", "()Ljava/lang/ClassLoader;");
    jobject parent = env->CallStaticObjectMethod(clCls, sysCl);
    jclass imCls = env->FindClass("dalvik/system/InMemoryDexClassLoader");
    if (!bb || !parent || !imCls) { env->ExceptionClear(); LOGW("no class loader"); return; }
    jmethodID ctor = env->GetMethodID(imCls, "<init>", "(Ljava/nio/ByteBuffer;Ljava/lang/ClassLoader;)V");
    jobject loader = env->NewObject(imCls, ctor, bb, parent);
    if (env->ExceptionCheck() || !loader) { env->ExceptionClear(); LOGW("dex load failed"); return; }
    jmethodID loadClass = env->GetMethodID(clCls, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;");
    auto hook = (jclass)env->CallObjectMethod(loader, loadClass, env->NewStringUTF(HOOK_CLASS));
    if (env->ExceptionCheck() || !hook) { env->ExceptionClear(); LOGW("FoxgateHook missing"); return; }
    jmethodID start = env->GetStaticMethodID(hook, "start", "(Ljava/lang/String;)V");
    if (!start) { env->ExceptionClear(); LOGW("FoxgateHook.start missing"); return; }
    env->CallStaticVoidMethod(hook, start, env->NewStringUTF(target.c_str()));
    if (env->ExceptionCheck()) { env->ExceptionClear(); LOGW("FoxgateHook.start threw"); return; }
    LOGI("hook started, target %s", target.c_str());
}

} // namespace

class PowerMenuModule : public zygisk::ModuleBase {
public:
    void onLoad(Api *a, JNIEnv *e) override { api = a; env = e; }

    void preAppSpecialize(AppSpecializeArgs *args) override {
        active = false;
        bool sysui = false;
        if (args->nice_name) {
            const char *name = env->GetStringUTFChars(args->nice_name, nullptr);
            if (name) { sysui = strcmp(name, SYSTEMUI) == 0; env->ReleaseStringUTFChars(args->nice_name, name); }
        }
        if (sysui) {
            int dirfd = api->getModuleDir();
            LOGI("System UI starting (module dir fd %d)", dirfd);
            if (dirfd >= 0) {
                mkdir("/data/adb/sovereign", 0700);   // installed from the store: no setup ran
                mkdir(GUARD_DIR, 0700);
                int gfd = open(GUARD_DIR, O_RDONLY | O_DIRECTORY | O_CLOEXEC);
                bool allowed = gfd < 0 || guardAllows(gfd);   // no guard dir: no guard
                if (gfd < 0) LOGW("no crash-guard dir %s (%s)", GUARD_DIR, strerror(errno));
                else close(gfd);
                if (allowed && readAll(dirfd, "classes.dex", dex) && !dex.empty()) {
                    std::vector<char> t;
                    target = DEFAULT_TARGET;
                    if (readAll(dirfd, "target", t) && !t.empty()) {
                        std::string s(t.begin(), t.end());
                        while (!s.empty() && (s.back() == '\n' || s.back() == ' ')) s.pop_back();
                        if (!s.empty() && s.size() < 200 && s.find('/') != std::string::npos) target = s;
                    }
                    active = true;
                } else {
                    LOGW("not hooking: guard tripped or classes.dex unreadable (%s)", strerror(errno));
                }
                close(dirfd);
            }
        }
        if (!active) api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
    }

    void postAppSpecialize(const AppSpecializeArgs *) override {
        if (active) startHook(env, dex, target);   // dex stays alive with the module
    }

private:
    Api *api = nullptr;
    JNIEnv *env = nullptr;
    bool active = false;
    std::vector<char> dex;
    std::string target;
};

REGISTER_ZYGISK_MODULE(PowerMenuModule)

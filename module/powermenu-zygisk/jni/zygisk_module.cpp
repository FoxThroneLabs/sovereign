// Sovereign Power-Menu — Zygisk module (self-contained, no LSPosed).
//
// Loaded by the device's Zygisk (Magisk/ZygiskNext) into every app process; we
// act only inside SystemUI. There we init LSPlant (ART Java-method hooking),
// load our helper dex, and hook the global-actions dialog's createActionItems().
// After it runs, PowerMenuInjector.install(dialog) appends Reboot-to-recovery /
// bootloader, which reboot through SystemUI's own PowerManager.
//
// Hooking stack (matches LSPlant's own reference setup):
//   - ShadowHook : inline hook backend (shadowhook_hook_sym_addr / _unhook)
//   - xDL        : libart symbol resolution incl. .symtab (xdl_sym / xdl_dsym),
//                  which is what LSPlant needs beyond the dynamic table
//   - LSPlant    : the Java-method hook itself
//
// STILL UNPROVEN until Cuttlefish: a wrong hook bootloops SystemUI. The flag
// gate + crash-guard below are the safety net.

#include <android/log.h>
#include <jni.h>
#include <sys/stat.h>
#include <unistd.h>
#include <dlfcn.h>

#include <string>
#include <vector>
#include <unordered_map>
#include <fstream>

#include "zygisk.hpp"
#include "lsplant.hpp"
#include "shadowhook.h"
extern "C" {
#include "xdl/xdl.h"
}

#define LOG_TAG "SovereignPowerMenu"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

using zygisk::Api;
using zygisk::AppSpecializeArgs;

namespace {

constexpr char SYSTEMUI[]  = "com.android.systemui";
constexpr char SOV_DIR[]   = "/data/adb/sovereign";
constexpr char FLAG_ON[]   = "/data/adb/sovereign/powermenu_on";
constexpr char FLAG_OFF[]  = "/data/adb/sovereign/powermenu_disabled";
// Probe mode: run the whole stack (dlopen deps, lsplant::Init, dex load, class +
// method resolution) and LOG each step, but stop short of lsplant::Hook so the
// power menu is never actually touched. The safe first proof on real hardware:
// if logcat shows "PROBE: ready", everything but the final hook is confirmed.
constexpr char FLAG_PROBE[] = "/data/adb/sovereign/powermenu_probe";
constexpr char DEX_PATH[]  = "/data/adb/modules/sovereign_powermenu/powermenu_injector.dex";

constexpr char INJECTOR[]  = "com.sovereign.powermenu.PowerMenuInjector";
constexpr char HOOKER[]    = "com.sovereign.powermenu.PowerMenuInjector$Hooker";

// Candidate global-actions dialog classes across versions/skins.
const char *kDialogClasses[] = {
    "com.android.systemui.globalactions.GlobalActionsDialogLite",
    "com.android.systemui.globalactions.GlobalActionsDialog",
};

bool fileExists(const char *p) { struct stat st{}; return ::stat(p, &st) == 0; }

// ShadowHook's unhook needs the stub it returned; LSPlant's unhooker is handed
// the hooked function address. Keep a small map so unhook (rarely called) works.
std::unordered_map<void *, void *> &hookStubs() {
    static std::unordered_map<void *, void *> m;
    return m;
}

bool gLsplantReady = false;

// --- Runtime loader for the hook libs ------------------------------------
// Zygisk loads exactly ONE module .so, from memory (no $ORIGIN), so any
// DT_NEEDED on liblsplant/libshadowhook would never resolve in the target
// process. Instead the module .so links neither; it dlopen()s them from its
// own install dir at runtime and resolves the handful of symbols it uses.
// Both libs are self-contained (only system deps), so plain dlopen suffices.
int (*p_shadowhook_init)(shadowhook_mode_t, bool) = nullptr;
void *(*p_shadowhook_hook_sym_addr)(void *, void *, void **) = nullptr;
int (*p_shadowhook_unhook)(void *) = nullptr;
bool (*p_lsplant_Init)(JNIEnv *, const lsplant::InitInfo &) = nullptr;
jobject (*p_lsplant_Hook)(JNIEnv *, jobject, jobject, jobject) = nullptr;

#if defined(__aarch64__)
constexpr char HOOK_LIB_DIR[] = "/data/adb/modules/sovereign_powermenu/lib/arm64-v8a";
#else
constexpr char HOOK_LIB_DIR[] = "/data/adb/modules/sovereign_powermenu/lib/armeabi-v7a";
#endif

bool gHookLibsReady = false;

bool loadHookLibs() {
    if (gHookLibsReady) return true;
    std::string sh = std::string(HOOK_LIB_DIR) + "/libshadowhook.so";
    std::string lp = std::string(HOOK_LIB_DIR) + "/liblsplant.so";

    void *hsh = dlopen(sh.c_str(), RTLD_NOW);
    if (hsh == nullptr) { LOGE("dlopen(%s) failed: %s", sh.c_str(), dlerror()); return false; }
    void *hlp = dlopen(lp.c_str(), RTLD_NOW);
    if (hlp == nullptr) { LOGE("dlopen(%s) failed: %s", lp.c_str(), dlerror()); return false; }

    p_shadowhook_init = reinterpret_cast<decltype(p_shadowhook_init)>(dlsym(hsh, "shadowhook_init"));
    p_shadowhook_hook_sym_addr = reinterpret_cast<decltype(p_shadowhook_hook_sym_addr)>(dlsym(hsh, "shadowhook_hook_sym_addr"));
    p_shadowhook_unhook = reinterpret_cast<decltype(p_shadowhook_unhook)>(dlsym(hsh, "shadowhook_unhook"));
    // lsplant exports C++ symbols in inline namespace v2 (mangled).
    p_lsplant_Init = reinterpret_cast<decltype(p_lsplant_Init)>(dlsym(hlp, "_ZN7lsplant2v24InitEP7_JNIEnvRKNS0_8InitInfoE"));
    p_lsplant_Hook = reinterpret_cast<decltype(p_lsplant_Hook)>(dlsym(hlp, "_ZN7lsplant2v24HookEP7_JNIEnvP8_jobjectS4_S4_"));

    if (!p_shadowhook_init || !p_shadowhook_hook_sym_addr || !p_shadowhook_unhook ||
        !p_lsplant_Init || !p_lsplant_Hook) {
        LOGE("dlsym missing: sh_init=%p hook=%p unhook=%p lp_init=%p lp_hook=%p",
             (void *)p_shadowhook_init, (void *)p_shadowhook_hook_sym_addr,
             (void *)p_shadowhook_unhook, (void *)p_lsplant_Init, (void *)p_lsplant_Hook);
        return false;
    }
    gHookLibsReady = true;
    LOGI("hook libs loaded from %s", HOOK_LIB_DIR);
    return true;
}

bool initLsplant(JNIEnv *env) {
    if (gLsplantReady) return true;
    if (!loadHookLibs()) { LOGE("hook libs not available"); return false; }

    if (p_shadowhook_init(SHADOWHOOK_MODE_UNIQUE, false) != 0) {
        LOGE("shadowhook_init failed");
        return false;
    }
    void *art = xdl_open("libart.so", XDL_DEFAULT);
    if (art == nullptr) {
        LOGE("xdl_open(libart.so) failed");
        return false;
    }

    lsplant::InitInfo info{
        .inline_hooker = [](void *target, void *hooker) -> void * {
            void *orig = nullptr;
            void *stub = p_shadowhook_hook_sym_addr(target, hooker, &orig);
            if (stub == nullptr) return nullptr;
            hookStubs()[orig] = stub;   // map backup -> stub for unhook
            return orig;
        },
        .inline_unhooker = [](void *func) -> bool {
            auto &m = hookStubs();
            auto it = m.find(func);
            if (it == m.end()) return false;
            bool ok = p_shadowhook_unhook(it->second) == 0;
            m.erase(it);
            return ok;
        },
        .art_symbol_resolver = [art](std::string_view name) -> void * {
            void *s = xdl_sym(art, name.data(), nullptr);
            return s ? s : xdl_dsym(art, name.data(), nullptr);
        },
        .art_symbol_prefix_resolver = [art](std::string_view name) -> void * {
            // Best-effort: exact first (covers most). Prefix-only symbols are
            // resolved on the device build; flagged as the live risk.
            void *s = xdl_sym(art, name.data(), nullptr);
            return s ? s : xdl_dsym(art, name.data(), nullptr);
        },
    };
    gLsplantReady = p_lsplant_Init(env, info);
    LOGI("lsplant::Init -> %d", gLsplantReady);
    return gLsplantReady;
}

// Build an InMemoryDexClassLoader over our helper dex, parented to SystemUI's
// own classloader so the injector can see SystemUI classes.
jobject loadInjectorLoader(JNIEnv *env, jobject parentLoader) {
    std::ifstream f(DEX_PATH, std::ios::binary | std::ios::ate);
    if (!f) { LOGE("dex not found: %s", DEX_PATH); return nullptr; }
    std::streamsize n = f.tellg();
    f.seekg(0);
    std::vector<char> buf(n);
    if (!f.read(buf.data(), n)) { LOGE("dex read failed"); return nullptr; }

    jobject bb = env->NewDirectByteBuffer(buf.data(), n);
    jclass cl = env->FindClass("dalvik/system/InMemoryDexClassLoader");
    if (cl == nullptr) { env->ExceptionClear(); LOGE("no InMemoryDexClassLoader"); return nullptr; }
    jmethodID ctor = env->GetMethodID(cl, "<init>",
        "(Ljava/nio/ByteBuffer;Ljava/lang/ClassLoader;)V");
    jobject loader = env->NewObject(cl, ctor, bb, parentLoader);
    if (env->ExceptionCheck()) { env->ExceptionClear(); return nullptr; }
    return loader ? env->NewGlobalRef(loader) : nullptr;
}

jclass loadClass(JNIEnv *env, jobject loader, const char *dottedName) {
    jclass lcl = env->GetObjectClass(loader);
    jmethodID loadM = env->GetMethodID(lcl, "loadClass",
        "(Ljava/lang/String;)Ljava/lang/Class;");
    jstring jn = env->NewStringUTF(dottedName);
    jobject c = env->CallObjectMethod(loader, loadM, jn);
    if (env->ExceptionCheck()) { env->ExceptionClear(); return nullptr; }
    return reinterpret_cast<jclass>(c);
}

// Resolve a java.lang.reflect.Method for a no-arg declared method by name.
jobject declaredMethod(JNIEnv *env, jclass clazz, const char *name,
                       jobjectArray paramTypes) {
    jclass clsClass = env->FindClass("java/lang/Class");
    jmethodID getM = env->GetMethodID(clsClass, "getDeclaredMethod",
        "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;");
    jstring jn = env->NewStringUTF(name);
    jobject m = env->CallObjectMethod(clazz, getM, jn, paramTypes);
    if (env->ExceptionCheck()) { env->ExceptionClear(); return nullptr; }
    if (m) {
        jclass me = env->GetObjectClass(m);
        jmethodID setAcc = env->GetMethodID(me, "setAccessible", "(Z)V");
        env->CallVoidMethod(m, setAcc, JNI_TRUE);
        env->ExceptionClear();
    }
    return m;
}

void installHook(JNIEnv *env) {
    if (!initLsplant(env)) return;

    // Resolve the dialog class via the app (SystemUI) classloader.
    jclass dialog = nullptr;
    for (auto name : kDialogClasses) {
        std::string slashed(name);
        for (auto &c : slashed) if (c == '.') c = '/';
        dialog = env->FindClass(slashed.c_str());
        if (env->ExceptionCheck()) { env->ExceptionClear(); dialog = nullptr; }
        if (dialog) { LOGI("dialog class: %s", name); break; }
    }
    if (!dialog) { LOGW("no global-actions dialog class found"); return; }

    jobject sysuiLoader = nullptr;
    {
        jclass clsClass = env->GetObjectClass(dialog);
        jmethodID getCl = env->GetMethodID(clsClass, "getClassLoader",
            "()Ljava/lang/ClassLoader;");
        sysuiLoader = env->CallObjectMethod(dialog, getCl);
        env->ExceptionClear();
    }

    jobject loader = loadInjectorLoader(env, sysuiLoader);
    if (!loader) { LOGW("injector dex load failed"); return; }

    jclass hookerCls = loadClass(env, loader, HOOKER);
    if (!hookerCls) { LOGW("Hooker class not found"); return; }

    // target: createActionItems() — no params.
    jobjectArray noParams = env->NewObjectArray(0, env->FindClass("java/lang/Class"), nullptr);
    jobject target = declaredMethod(env, dialog, "createActionItems", noParams);
    if (!target) { LOGW("createActionItems() not found on this build"); return; }

    // hooker instance + its callback(Object[]) method.
    jmethodID hookerCtor = env->GetMethodID(hookerCls, "<init>", "()V");
    jobject hooker = env->NewObject(hookerCls, hookerCtor);
    jobjectArray objArr1 = env->NewObjectArray(1, env->FindClass("java/lang/Class"),
        env->FindClass("[Ljava/lang/Object;"));
    jobject callback = declaredMethod(env, hookerCls, "callback", objArr1);
    if (!callback) { LOGW("Hooker.callback not found"); return; }

    // Staged proof: in probe mode everything above is confirmed; stop before the
    // ART hook so the menu is untouched and SystemUI can't bootloop from it.
    if (fileExists(FLAG_PROBE)) {
        LOGI("PROBE: ready — lsplant init + dex + dialog class + createActionItems all resolved; skipping lsplant::Hook");
        return;
    }

    jobject backup = p_lsplant_Hook(env, target, hooker, callback);
    if (!backup) { LOGW("lsplant::Hook returned null"); return; }

    // Store backup into hooker.backup so the callback can call the original.
    jfieldID backupF = env->GetFieldID(hookerCls, "backup", "Ljava/lang/reflect/Method;");
    if (backupF) env->SetObjectField(hooker, backupF, backup);
    env->NewGlobalRef(hooker);  // keep the hooker alive for the process lifetime

    LOGI("createActionItems hooked");
}

} // namespace

class PowerMenuModule : public zygisk::ModuleBase {
public:
    void onLoad(Api *api, JNIEnv *env) override { this->api = api; this->env = env; }

    void preAppSpecialize(AppSpecializeArgs *args) override {
        isTarget = false;
        if (args->nice_name != nullptr) {
            const char *name = env->GetStringUTFChars(args->nice_name, nullptr);
            if (name) {
                isTarget = (std::string(name) == SYSTEMUI);
                env->ReleaseStringUTFChars(args->nice_name, name);
            }
        }
        if (isTarget && (fileExists(FLAG_OFF) || !fileExists(FLAG_ON))) isTarget = false;
        if (!isTarget) api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
    }

    void postAppSpecialize(const AppSpecializeArgs *) override {
        if (!isTarget) return;
        ::mkdir(SOV_DIR, 0700);   // crash-guard dir (counter managed app-side)
        installHook(env);
    }

private:
    Api *api = nullptr;
    JNIEnv *env = nullptr;
    bool isTarget = false;
};

REGISTER_ZYGISK_MODULE(PowerMenuModule)

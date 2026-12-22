// Sovereign Power-Menu — Zygisk module (self-contained, no LSPosed).
//
// Loaded by the device's Zygisk (Magisk/ZygiskNext) into every app process; we
// act only inside SystemUI. There we LSPlant-hook the global-actions dialog's
// createActionItems() and, after it runs, hand the dialog to our helper dex
// (PowerMenuInjector.install) which appends Reboot-to-recovery/bootloader.
//
// This is the piece that makes the module run *in Sovereign's own module*,
// instead of relying on the LSPosed app: LSPosed's job (ART hooking) is done
// here with embedded LSPlant.
//
// STATUS: structure + control flow are real; the three native integrations
// marked [NATIVE-TODO] (LSPlant init, helper-dex load, the createActionItems
// hook) are the remaining work, and the whole thing must be NDK-built and
// proven on Cuttlefish before any device — a wrong hook bootloops SystemUI.
// Safety flags below mirror the Xposed version so the crash-guard still applies.

#include <android/log.h>
#include <jni.h>
#include <string>
#include <sys/stat.h>
#include <unistd.h>

#include "zygisk.hpp"   // Magisk's Zygisk API header — vendor from Magisk (see README)

#define LOG_TAG "SovereignPowerMenu"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN,  LOG_TAG, __VA_ARGS__)

using zygisk::Api;
using zygisk::AppSpecializeArgs;

namespace {

constexpr char SYSTEMUI[]   = "com.android.systemui";
constexpr char SOV_DIR[]    = "/data/adb/sovereign";
constexpr char FLAG_ON[]    = "/data/adb/sovereign/powermenu_on";
constexpr char FLAG_OFF[]   = "/data/adb/sovereign/powermenu_disabled";

bool fileExists(const char *p) {
    struct stat st{};
    return ::stat(p, &st) == 0;
}

} // namespace

class PowerMenuModule : public zygisk::ModuleBase {
public:
    void onLoad(Api *api, JNIEnv *env) override {
        this->api = api;
        this->env = env;
    }

    void preAppSpecialize(AppSpecializeArgs *args) override {
        // Decide as early as possible whether this process is SystemUI; if not,
        // ask Zygisk to unload us from this process so we add zero overhead.
        isTarget = false;
        if (args->nice_name == nullptr) return;

        const char *name = env->GetStringUTFChars(args->nice_name, nullptr);
        if (name != nullptr) {
            isTarget = (std::string(name) == SYSTEMUI);
            env->ReleaseStringUTFChars(args->nice_name, name);
        }

        if (!isTarget) {
            api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
            return;
        }

        // Master switches (work with no UI: drop a file from recovery/adb).
        if (fileExists(FLAG_OFF) || !fileExists(FLAG_ON)) {
            isTarget = false;
            api->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
        }
    }

    void postAppSpecialize(const AppSpecializeArgs *) override {
        if (!isTarget) return;
        armCrashGuard();
        installHook();
    }

private:
    Api *api = nullptr;
    JNIEnv *env = nullptr;
    bool isTarget = false;

    void installHook() {
        // [NATIVE-TODO 1] Initialise LSPlant once:
        //   lsplant::Init(env, { inline_hooker, inline_unhooker,
        //                        art_symbol_resolver, art_symbol_name_resolver });
        //   Provide the inline backend with ShadowHook or Dobby (see README).
        //
        // [NATIVE-TODO 2] Load the helper dex (PowerMenuInjector) into the
        //   SystemUI classloader via InMemoryDexClassLoader so we can call
        //   PowerMenuInjector.install(dialog) from the hook. The dex ships in
        //   the module and is read here.
        //
        // [NATIVE-TODO 3] Resolve GlobalActionsDialogLite (fallback
        //   GlobalActionsDialog) and its no-arg createActionItems(), then
        //   lsplant::Hook it so the post-callback does:
        //       PowerMenuInjector.install(thisObject);
        //   routed through the helper dex. Wrap in try/catch; on any failure,
        //   do nothing (no items) rather than crash SystemUI.
        LOGI("SystemUI reached; hook install pending native LSPlant wiring");
    }

    void armCrashGuard() {
        // Mirrors the Xposed build: touch an arming marker before hooking; a
        // companion (or the Sovereign app) clears it after SystemUI stays up,
        // and counts a fast crash otherwise, self-disabling past the threshold.
        ::mkdir(SOV_DIR, 0700);
        // Detailed counter logic lives with the app side / companion; left here
        // as the integration point so the guard stays consistent across builds.
    }
};

// Register the module with Zygisk.
REGISTER_ZYGISK_MODULE(PowerMenuModule)

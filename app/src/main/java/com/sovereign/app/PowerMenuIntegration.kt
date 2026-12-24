package com.sovereign.app

import android.content.Context
import android.content.pm.PackageManager

/**
 * PowerMenuIntegration — the Sovereign-side glue for the power-menu feature.
 *
 * The actual power-menu items are added by an Xposed/LSPosed module that runs
 * inside SystemUI (see module/powermenu/). LSPosed is the host framework: it is
 * itself a Zygisk module that provides the Xposed hooking API, so it rides on
 * the phone's existing Magisk + Zygisk. This object is what the app uses to tell
 * the user where they are in the setup and to flip the feature on/off.
 *
 * Why this is detect-and-guide, not one-tap auto-install:
 *   - LSPosed ships as a Zygisk module zip with a customize.sh installer.
 *     MagiskModuleEngine installs CORE-format modules only and refuses
 *     customize.sh/zygisk, so Sovereign cannot cleanly flash LSPosed itself yet
 *     (that needs the engine's Zygisk-support work — see the spec's dependency
 *     chain). Installing LSPosed is a one-tap Magisk-module install the user
 *     does in the Magisk app; we detect it and point them there.
 *   - Our module is a normal APK; LSPosed discovers it by its xposedmodule
 *     metadata once installed. Enabling it + scoping it to System UI is done in
 *     LSPosed Manager. Programmatic enable touches LSPosed's private config and
 *     is version-specific/unproven, so we guide rather than fake it.
 *
 * The one thing that is fully ours and reliable: the feature flag file the
 * module reads. Everything blocks on root — call off the main thread.
 */
object PowerMenuIntegration {

    /** Package of the power-menu Xposed module (module/powermenu/). */
    const val MODULE_PKG = "com.sovereign.powermenu"

    /** Flag the in-SystemUI module checks; OFF unless this exists. */
    private const val SOV_DIR = "/data/adb/sovereign"
    private const val FLAG_ON = "$SOV_DIR/powermenu_on"
    private const val FLAG_DISABLE = "$SOV_DIR/powermenu_disabled"

    /** Where a flashed LSPosed (Zygisk flavour) lands, plus its manager app ids. */
    private val LSPOSED_MODULE_DIRS = listOf(
        "/data/adb/modules/zygisk_lsposed",
        "/data/adb/modules/riru_lsposed",
        "/data/adb/lspd"
    )
    private val LSPOSED_MANAGER_PKGS = listOf(
        "org.lsposed.manager",         // bundled manager (no launcher icon)
        "io.github.lsposed.manager",
        "org.lsposed.lspd"
    )

    enum class Step { NEED_LSPOSED, NEED_MODULE, NEED_ENABLE_IN_MANAGER, READY }

    data class Status(
        val rooted: Boolean,
        val lsposedPresent: Boolean,
        val moduleInstalled: Boolean,
        val featureOn: Boolean,
        val hardDisabled: Boolean
    ) {
        /** The next thing the user has to do. */
        val step: Step
            get() = when {
                !lsposedPresent -> Step.NEED_LSPOSED
                !moduleInstalled -> Step.NEED_MODULE
                // We can't read LSPosed's own enable state reliably, so once the
                // pieces are present we treat the scope-enable as the user's step
                // and the flag file as the on/off they control from here.
                !featureOn -> Step.NEED_ENABLE_IN_MANAGER
                else -> Step.READY
            }
    }

    /** Snapshot of the setup. Blocks (root checks); call on Dispatchers.IO. */
    suspend fun detect(context: Context): Status {
        val rooted = RootShell.isRooted()
        val lsposed = rooted && LSPOSED_MODULE_DIRS.any {
            RootShell.execute("test -e \"$it\" && echo ok").contains("ok")
        } || LSPOSED_MANAGER_PKGS.any { isInstalled(context, it) }
        val module = isInstalled(context, MODULE_PKG)
        val on = rooted && RootShell.execute("test -e \"$FLAG_ON\" && echo ok").contains("ok")
        val hardOff = rooted && RootShell.execute("test -e \"$FLAG_DISABLE\" && echo ok").contains("ok")
        return Status(
            rooted = rooted,
            lsposedPresent = lsposed,
            moduleInstalled = module,
            featureOn = on,
            hardDisabled = hardOff
        )
    }

    /**
     * Turn the feature on/off via the flag file the module reads. Turning on also
     * clears any hard-disable left by the crash guard (a deliberate user action
     * re-arms it). Returns true on success.
     */
    suspend fun setFeatureEnabled(on: Boolean): Boolean {
        if (!RootShell.isRooted()) return false
        return if (on) {
            RootShell.execute(
                "mkdir -p \"$SOV_DIR\" && rm -f \"$FLAG_DISABLE\" && touch \"$FLAG_ON\" && echo ok"
            ).contains("ok")
        } else {
            RootShell.execute("rm -f \"$FLAG_ON\" && echo ok").contains("ok")
        }
    }

    /** Human-readable next-step guidance for the Throne toggle UI. */
    fun guidance(step: Step): String = when (step) {
        Step.NEED_LSPOSED ->
            tr(R.string.pmim_install_lsposed_first_open_magisk_u2192)
        Step.NEED_MODULE ->
            tr(R.string.pmi_install_the_sovereign_power_menu_module)
        Step.NEED_ENABLE_IN_MANAGER ->
            tr(R.string.pmim_in_lsposed_manager_enable_u201csovereign_power)
        Step.READY ->
            tr(R.string.pmim_active_long_press_power_u2192_you)
    }

    private fun isInstalled(context: Context, pkg: String): Boolean = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    } catch (e: Exception) {
        false
    }
}

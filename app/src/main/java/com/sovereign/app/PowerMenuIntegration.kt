package com.sovereign.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.io.File

/**
 * The app side of Sovereign's System UI module: the Foxgate power menu here, and in
 * their own files the Sovereign Island, the fox volume panel, the Kitsune look and the
 * charger signal.
 * (The module's id is still sovereign_powermenu, so older installs update in place.)
 *
 * Sovereign's own Zygisk module (module/powermenu-zygisk, bundled here as
 * assets/powermenu/sovereign_powermenu.zip) runs a small hook inside System UI. When
 * the power button is held on an unlocked phone, it opens PowerMenuActivity instead
 * of Android's menu. If that activity can't open, Android's own menu shows.
 *
 * Two switches:
 *   - the module (installed through MagiskModuleEngine; takes effect after a restart);
 *   - PowerMenuActivity's enabled state: the everyday on/off, instant, no restart.
 * The module's crash guard writes 'tripped' when System UI keeps restarting; rearm()
 * clears it.
 */
object PowerMenuIntegration {

    const val MODULE_ID = "sovereign_powermenu"
    /** versionCode of the module bundled in this build (module/powermenu-zygisk/module.prop). */
    const val BUNDLED_VERSION = 11
    /** First module version that passes the charger's plug events on (PlugReceiver). */
    const val PLUG_VERSION = 4
    const val STOCK_SPELL = "@stock"
    private const val ACTION_STOCK = "com.sovereign.powermenu.SHOW_STOCK"
    private const val ASSET = "powermenu/sovereign_powermenu.zip"
    private const val DIR = "${MagiskModuleEngine.MODULES_DIR}/$MODULE_ID"
    private const val STAGED = "/data/adb/modules_update/$MODULE_ID"
    /** The module's crash-guard state (sysui_starts, tripped). */
    private const val GUARD = "/data/adb/sovereign/powermenu"

    data class Status(
        val rooted: Boolean,
        val zygiskOn: Boolean,
        val installedVersion: Int?,   // null: not installed
        val waitingForRestart: Boolean,
        val removing: Boolean,
        val tripped: Boolean,
        val foxgateOn: Boolean
    ) {
        val installed: Boolean get() = installedVersion != null && !removing
        val outdated: Boolean get() = installedVersion != null && installedVersion < BUNDLED_VERSION
    }

    /** Snapshot of the setup. Uses root; call off the main thread. */
    suspend fun detect(context: Context): Status {
        val on = foxgateOn(context)
        if (!RootShell.isRooted()) return Status(false, false, null, false, false, false, on)
        val zygisk = try { ZygiskControl.detect().on } catch (e: Exception) { false }
        val out = RootShell.execute(
            "for d in $STAGED $DIR; do [ -f \$d/module.prop ] && grep '^versionCode=' \$d/module.prop | head -1; done; " +
            "[ -d $STAGED ] || [ -f $DIR/update ] && echo WAIT; " +
            "[ -f $DIR/remove ] && echo REMOVE; [ -f $GUARD/tripped ] && echo TRIPPED"
        )
        val version = Regex("versionCode=(\\d+)").find(out)?.groupValues?.get(1)?.toIntOrNull()
        return Status(
            rooted = true,
            zygiskOn = zygisk,
            installedVersion = version,
            waitingForRestart = out.contains("WAIT"),
            removing = out.contains("REMOVE"),
            tripped = out.contains("TRIPPED"),
            foxgateOn = on
        )
    }

    /** Installs (or updates) the bundled module. Returns null on success, else the error. */
    suspend fun install(context: Context): String? {
        val zip = File(context.cacheDir, "sovereign_powermenu.zip")
        try {
            context.assets.open(ASSET).use { input -> zip.outputStream().use { input.copyTo(it) } }
        } catch (e: Exception) {
            return "Error: the module is missing from this build"
        }
        val res = MagiskModuleEngine.installZip(context, zip)
        zip.delete()
        if (res != MODULE_ID) return res
        // A build with another package name (the Debug app) points the hook at itself.
        val target = "${context.packageName}/${PowerMenuActivity::class.java.name}"
        val write = if (context.packageName == "com.sovereign.app") "rm -f \$d/target"
            else "echo '$target' > \$d/target"
        RootShell.execute(
            "for d in $STAGED $DIR; do [ -d \$d ] && { $write; rm -f \$d/remove; }; done; " +
            "mkdir -p $GUARD && rm -f $GUARD/tripped $GUARD/sysui_starts"
        )
        return null
    }

    /** Takes the module out at the next restart; everything it draws goes off now. */
    suspend fun remove(context: Context) {
        setFoxgate(context, false)
        RootShell.execute("settings delete global ${FoxVolume.KEY}; settings delete global ${SovereignIsland.KEY}; settings delete global ${SovereignIsland.KEY_WITHOUT}; ${KitsuneLook.CLEAR}; rm -rf $STAGED; [ -d $DIR ] && touch $DIR/remove")
    }

    /** Clears the crash guard and restarts System UI so the hook comes back now. */
    suspend fun rearm() {
        RootShell.execute("rm -f $GUARD/tripped $GUARD/sysui_starts && killall com.android.systemui")
    }

    fun foxgateOn(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(component(context)) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    /** The everyday switch: works at once, no restart. */
    fun setFoxgate(context: Context, on: Boolean) {
        context.packageManager.setComponentEnabledSetting(
            component(context),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            PackageManager.DONT_KILL_APP
        )
    }

    /** Asks the hook for Android's own power menu, once. */
    fun showStockMenu(context: Context) {
        context.sendBroadcast(Intent(ACTION_STOCK).setPackage("com.android.systemui"))
    }

    private fun component(context: Context) = ComponentName(context, PowerMenuActivity::class.java)
}

package com.sovereign.app

import android.content.Context
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * MagiskEnv — the "additional setup" step the stock Magisk app performs after a
 * fresh flash, which Sovereign (acting as the Magisk manager) never did.
 *
 * Why it matters (proven 2026-12-24 on the Android 17 VM and the phone; see
 * Magisk v31 native/src/core/bootstages.rs + module.rs): magiskd's post-fs-data
 * stage calls setup_magisk_env(), which requires /data/adb/magisk/busybox. With
 * it missing, the engine logs "Magisk environment incomplete, abort" and returns
 * BEFORE handle_modules(). handle_modules() is what magic-mounts modules AND
 * injects `su` onto PATH (inject_magisk_bins). So with an empty /data/adb/magisk,
 * only Sovereign (which hunts the hidden /debug_ramdisk/su) gets root; every other
 * root app looks on PATH, finds no su, and reports "not rooted".
 *
 * This copies the engine files Sovereign already bundles (jniLibs + two scripts)
 * into /data/adb/magisk, as root, like the stock app. It takes effect on the next
 * boot. Guarded so it only ever touches Sovereign's OWN fork of the engine, and
 * only when the bundled binaries are the same build as the running engine.
 */
object MagiskEnv {
    private const val TAG = "SovMagiskEnv"
    const val DATABIN = "/data/adb/magisk"
    private const val STAGE = "/data/adb/magisk.sovstage"
    private const val NOTIF_ID = 0x5E1F

    /** jniLibs file -> its name inside /data/adb/magisk (stock Magisk layout). */
    private val NATIVE = listOf(
        "libbusybox.so" to "busybox",
        "libmagisk.so" to "magisk",
        "libmagiskinit.so" to "magiskinit",
        "libmagiskboot.so" to "magiskboot",
        "libmagiskpolicy.so" to "magiskpolicy",
        "libinit-ld.so" to "init-ld",
    )
    private val SCRIPTS = listOf("util_functions.sh", "boot_patch.sh")

    /** True when magiskd's environment check will pass (busybox present). */
    suspend fun isComplete(): Boolean = withContext(Dispatchers.IO) {
        ForeignRoot.execute("[ -f $DATABIN/busybox ] && echo SOV_ENV_PRESENT")
            ?.output?.contains("SOV_ENV_PRESENT") == true
    }

    /**
     * Install the environment if it is missing. No-op unless the Magisk engine is
     * the active backend. Posts a one-time "restart once" notification on success.
     * Returns true when the environment is (now) complete.
     */
    suspend fun ensure(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (GrantSource.backend() != GrantSource.Backend.MAGISK) return@withContext false
        if (isComplete()) {
            Log.i(TAG, "environment already complete")
            return@withContext true
        }
        val ok = install(context)
        if (ok) notifyRestart(context.applicationContext)
        ok
    }

    private suspend fun install(context: Context): Boolean = withContext(Dispatchers.IO) {
        val nd = File(context.applicationInfo.nativeLibraryDir)
        val missing = NATIVE.map { it.first }.filterNot { File(nd, it).isFile }
        if (missing.isNotEmpty()) {
            Log.w(TAG, "bundled engine files missing: $missing")
            return@withContext false
        }

        // Assets are not files on disk: stage the scripts where root can read them.
        val scriptDir = File(context.cacheDir, "magisk_env").apply {
            deleteRecursively(); mkdirs()
        }
        try {
            for (s in SCRIPTS) {
                context.assets.open("magisk/$s").use { input ->
                    File(scriptDir, s).outputStream().use { input.copyTo(it) }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not stage scripts: $e")
            return@withContext false
        }

        val copies = buildString {
            for ((src, dst) in NATIVE) append("cp -f '${File(nd, src).absolutePath}' \$T/$dst || exit 2\n")
            for (s in SCRIPTS) append("cp -f '${File(scriptDir, s).absolutePath}' \$T/$s || exit 2\n")
        }
        // Stage under real names (magisk dispatches on its own name), verify the
        // staged build matches the running engine AND that the engine is our fork,
        // then move it into place. Anything else leaves /data/adb/magisk untouched.
        val script = """
            T=$STAGE; B=$DATABIN
            rm -rf ${'$'}T; mkdir -p ${'$'}T || exit 2
            $copies
            chmod 0755 ${'$'}T/*
            BIN="${'$'}(${'$'}T/magisk -c)"
            RUN="${'$'}(magisk -v) (${'$'}(magisk -V))"
            echo "SOV_ENV_BIN=${'$'}BIN"
            echo "SOV_ENV_RUN=${'$'}RUN"
            case "${'$'}RUN" in *sovereign*) ;; *) rm -rf ${'$'}T; echo SOV_ENV_NOT_OURS; exit 3;; esac
            [ "${'$'}BIN" = "${'$'}RUN" ] || { rm -rf ${'$'}T; echo SOV_ENV_MISMATCH; exit 4; }
            echo "SOV_ENV_ZYGISK=${'$'}(magisk --sqlite "SELECT value FROM settings WHERE key='zygisk'")"
            rm -rf ${'$'}B && mv ${'$'}T ${'$'}B || exit 5
            chown -R 0:0 ${'$'}B; chmod 0755 ${'$'}B ${'$'}B/*
            restorecon -R ${'$'}B 2>/dev/null
            [ -f ${'$'}B/busybox ] && echo SOV_ENV_OK
        """.trimIndent()

        val r = ForeignRoot.execute(script)
        scriptDir.deleteRecursively()
        val out = r?.output.orEmpty()
        out.lines().filter { it.startsWith("SOV_ENV") }.forEach { Log.i(TAG, it) }
        val ok = r != null && out.contains("SOV_ENV_OK")
        Log.i(TAG, "install ${if (ok) "OK" else "FAILED exit=${r?.exitCode}"}")
        ok
    }

    private fun notifyRestart(context: Context) {
        SuAccess.ensureChannel(context)
        val nmc = NotificationManagerCompat.from(context)
        if (!nmc.areNotificationsEnabled()) return
        val n = NotificationCompat.Builder(context, SuAccess.CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(context.getString(R.string.magisk_env_ready_title))
            .setContentText(context.getString(R.string.magisk_env_ready_text))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(context.getString(R.string.magisk_env_ready_text))
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        try {
            nmc.notify(NOTIF_ID, n)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted; the log line is the record.
        }
    }
}

package com.sovereign.app

import android.content.Context
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * EngineBootGuard — Bootloop Guard for every root engine, not only sovereignd.
 *
 * Sovereign's own daemon has its tiered guard (BootloopGuard / rescue.rs). This
 * object covers the engines a phone actually runs today:
 *
 *  - MAGISK (Sovereign's bundled engine or a normal Magisk): Magisk v31.1 has its
 *    own counter (core/bootstages.rs post_fs_data): on the third start in a row
 *    (2 failed boots) it turns off every module and Zygisk - and from then on it
 *    skips every boot script, so nothing could act on a phone that still fails.
 *    So on Magisk Sovereign's own guard script pair takes over: it keeps Magisk's
 *    count at 0, does the same stage 1 itself (remembering exactly what it turned
 *    off), and adds stage 2, Auto-Unroot (AutoUnroot.kt): after
 *    [UNROOT_FAILED_BOOTS] failed boots it puts the stock image back. With the
 *    scripts gone (or broken), Magisk's own counter works as before. Magisk's
 *    volume-key safe mode is still noticed through its log line and the snapshot.
 *
 *  - KERNELSU / APATCH: they run /data/adb/post-fs-data.d + service.d scripts but
 *    have no automatic counter (only a volume-key safe mode). The same guard
 *    script pair, stage 1 only (no stock rebuild for these engines).
 *
 *  - KERNEL_PATCH (Sovereign's kernel method): KernelPatch has no module system,
 *    so there is nothing to turn off. KernelPatch's safe mode (volume-down while
 *    booting) and the stock boot.img are the way back. Reported as "not needed".
 *
 * All root work goes through ForeignRoot (any su, or the kernel lane).
 */
object EngineBootGuard {
    private const val TAG = "SovBootGuard"

    enum class Engine { DAEMON, MAGISK, KERNELSU, APATCH, KERNEL_PATCH, NONE }

    private const val GUARD_DIR = "/data/adb/sovereign/bootguard"
    private const val PFD_PATH = "/data/adb/post-fs-data.d/sovereign_bootguard.sh"
    private const val SVC_PATH = "/data/adb/service.d/sovereign_bootguard_ok.sh"
    private const val SCRIPT_TAG = "Sovereign Bootloop Guard v2"

    /** Failed boots in a row before the script guard turns modules off (Magisk's own number). */
    const val SCRIPT_FAILED_BOOTS = 2

    /** Failed boots in a row before Auto-Unroot puts the stock image back (2 more with modules off). */
    const val UNROOT_FAILED_BOOTS = 4

    private const val PREFS = "sovereign_prefs"
    private const val SNAP_MODULES = "bootguard_magisk_enabled_modules"
    private const val SNAP_ZYGISK = "bootguard_magisk_zygisk_on"
    private const val TRIPPED_MAGISK = "bootguard_magisk_safe_mode_seen"
    private const val SAFE_MODE_ASKED = "bootguard_safe_mode_asked"
    private const val SAFE_MODE_CHOSEN = "bootguard_safe_mode_chosen"

    // Runs early in every boot. $n = boots that started but never finished.
    private val PFD_SCRIPT = """
        |#!/system/bin/sh
        |# $SCRIPT_TAG - installed by the Sovereign app.
        |# Runs early in every boot and counts boots that never finish. After
        |# $SCRIPT_FAILED_BOOTS failed boots in a row it turns off every enabled module (and Zygisk
        |# on Magisk) and remembers which, so Sovereign can turn exactly those back on.
        |# On Magisk, after $UNROOT_FAILED_BOOTS it puts the stock boot image Sovereign prepared
        |# back and restarts without root (Auto-Unroot). Its partner in service.d
        |# resets the count once a boot completes. Delete both files to remove the
        |# guard (Magisk's own counter then works again).
        |umask 077
        |D=$GUARD_DIR
        |mkdir -p "${'$'}D" || exit 0
        |n=${'$'}(cat "${'$'}D/count" 2>/dev/null)
        |case "${'$'}n" in ''|*[!0-9]*) n=0 ;; esac
        |echo ${'$'}((n + 1)) > "${'$'}D/count"
        |MG=
        |command -v magisk >/dev/null 2>&1 && MG=1
        |# Magisk stops running boot scripts once its own counter trips; keep it at 0
        |# so this guard keeps running. (It reads the count before scripts run.)
        |[ -n "${'$'}MG" ] && magisk --sqlite "REPLACE INTO settings (key,value) VALUES('bootloop',0)" >/dev/null 2>&1
        |sync
        |# Stage 1: modules off (Magisk: Zygisk too). Applies to this boot already.
        |if [ "${'$'}n" -ge $SCRIPT_FAILED_BOOTS ] && [ ! -f "${'$'}D/tripped" ]; then
        |    for m in /data/adb/modules/*; do
        |        [ -d "${'$'}m" ] || continue
        |        [ -f "${'$'}m/disable" ] && continue
        |        touch "${'$'}m/disable" && echo "${'$'}{m##*/}" >> "${'$'}D/disabled"
        |    done
        |    if [ -n "${'$'}MG" ]; then
        |        case "${'$'}(magisk --sqlite "SELECT value FROM settings WHERE key='zygisk'" 2>/dev/null)" in
        |            *value=1*) echo 1 > "${'$'}D/zygisk_was_on"
        |                magisk --sqlite "REPLACE INTO settings (key,value) VALUES('zygisk',0)" >/dev/null 2>&1 ;;
        |        esac
        |    fi
        |    date +%s > "${'$'}D/tripped"
        |    sync
        |fi
        |# Stage 2 (Auto-Unroot, Magisk): only with an image the app prepared, on the
        |# same slot, while the partition still holds exactly the prepared image.
        |[ "${'$'}n" -ge $UNROOT_FAILED_BOOTS ] || exit 0
        |[ -f "${'$'}D/unroot.conf" ] && [ ! -f "${'$'}D/unrooted" ] || exit 0
        |. "${'$'}D/unroot.conf"
        |[ "${'$'}ENABLED" = 1 ] || exit 0
        |[ "${'$'}(getprop ro.boot.slot_suffix)" = "${'$'}SLOT" ] || exit 0
        |[ -e "${'$'}PART" ] || exit 0
        |[ "${'$'}(sha256sum "${'$'}PART" | cut -d' ' -f1)" = "${'$'}PATCHED_SHA" ] || { date +%s > "${'$'}D/unroot_skipped"; exit 0; }
        |[ "${'$'}(sha256sum "${'$'}D/stock.img" | cut -d' ' -f1)" = "${'$'}STOCK_SHA" ] || exit 0
        |dd if="${'$'}D/stock.img" of="${'$'}PART" bs=4M conv=fsync 2>/dev/null
        |sync
        |if [ "${'$'}(head -c "${'$'}STOCK_LEN" "${'$'}PART" | sha256sum | cut -d' ' -f1)" != "${'$'}STOCK_SHA" ]; then
        |    dd if="${'$'}D/patched.img" of="${'$'}PART" bs=4M conv=fsync 2>/dev/null
        |    sync
        |    date +%s > "${'$'}D/unroot_failed"
        |    exit 0
        |fi
        |date +%s > "${'$'}D/unrooted"
        |echo 0 > "${'$'}D/count"
        |if [ -n "${'$'}MARK" ]; then
        |    echo "${'$'}(date +%s) ${'$'}n ${'$'}NAME" > "${'$'}MARK" && chown "${'$'}MARK_UID:${'$'}MARK_UID" "${'$'}MARK" && chmod 0600 "${'$'}MARK" && chcon "${'$'}MARK_CTX" "${'$'}MARK"
        |fi
        |sync
        |/system/bin/reboot || setprop sys.powerctl reboot
        |exit 0
        |""".trimMargin()

    // Marks a boot healthy: boot_completed, then 30 s still up.
    private val SVC_SCRIPT = """
        |#!/system/bin/sh
        |# $SCRIPT_TAG - installed by the Sovereign app.
        |# Marks this boot healthy (boot completed and stayed up 30 s) by
        |# resetting the failed-boot count kept by post-fs-data.d/sovereign_bootguard.sh.
        |(
        |    i=0
        |    until [ "${'$'}(getprop sys.boot_completed)" = "1" ]; do
        |        sleep 5
        |        i=${'$'}((i + 5))
        |        [ "${'$'}i" -ge 900 ] && exit 0
        |    done
        |    sleep 30
        |    echo 0 > $GUARD_DIR/count && sync
        |) &
        |""".trimMargin()

    data class Status(val engine: Engine, val tripped: Boolean)

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Root command on whatever engine answers; null when there is no root. */
    private suspend fun root(cmd: String): FoxlinkLane.LaneResult? = ForeignRoot.execute(cmd)

    /** Which engine runs this boot. */
    suspend fun engine(context: Context): Engine = withContext(Dispatchers.IO) {
        if (runCatching { SovereignSu.ping() != null }.getOrDefault(false)) return@withContext Engine.DAEMON
        val r = root(
            "if [ -n \"$(pidof magiskd)\" ]; then echo magisk; " +
                "elif [ -f /data/adb/ksud ]; then echo ksu; " +
                "elif [ -f /data/adb/apd ]; then echo apatch; " +
                "else echo none; fi"
        )
        when (r?.output?.trim()?.lineSequence()?.lastOrNull()?.trim()) {
            "magisk" -> Engine.MAGISK
            "ksu" -> Engine.KERNELSU
            "apatch" -> Engine.APATCH
            else -> {
                KernelRoot.register(context)
                if (KernelRoot.isActive(context)) Engine.KERNEL_PATCH else Engine.NONE
            }
        }
    }

    /**
     * Boot-time and app-start work: keep the right guard in place and, on Magisk,
     * notice a safe-mode boot or refresh the snapshot. Never throws.
     */
    suspend fun refresh(context: Context, atBoot: Boolean): Status = withContext(Dispatchers.IO) {
        val engine = engine(context)
        try {
            when (engine) {
                Engine.KERNELSU, Engine.APATCH -> {
                    ensureScripts()
                    Status(engine, scriptTripped())
                }
                Engine.MAGISK -> {
                    ensureScripts()   // takes over from Magisk's counter (see header)
                    if (atBoot && magiskSafeModeThisBoot()) {
                        prefs(context).edit().putBoolean(TRIPPED_MAGISK, true).apply()
                    }
                    noticeChosenSafeMode(context)
                    val tripped = scriptTripped() || prefs(context).getBoolean(TRIPPED_MAGISK, false)
                    if (!tripped) snapshotMagisk(context)
                    // Even with modules still off: a re-root must re-arm stage 2.
                    AutoUnroot.arm(context)
                    Status(engine, tripped)
                }
                else -> Status(engine, false)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "refresh failed: ${e.javaClass.simpleName}: ${e.message}")
            Status(engine, false)
        }
    }

    // ---- script guard (KernelSU / APatch) --------------------------------------

    private fun b64(s: String) = Base64.encodeToString(s.toByteArray(), Base64.NO_WRAP)

    private suspend fun ensureScripts() {
        val have = root("grep -l '$SCRIPT_TAG' $PFD_PATH $SVC_PATH 2>/dev/null | wc -l")
            ?.output?.trim()?.toIntOrNull() ?: 0
        if (have == 2) return
        val r = root(
            "mkdir -p /data/adb/post-fs-data.d /data/adb/service.d $GUARD_DIR && " +
                "echo ${b64(PFD_SCRIPT)} | base64 -d > $PFD_PATH && " +
                "echo ${b64(SVC_SCRIPT)} | base64 -d > $SVC_PATH && " +
                "chmod 0755 $PFD_PATH $SVC_PATH && chmod 0700 $GUARD_DIR && echo ok"
        )
        Log.i(TAG, "guard scripts installed: ${r?.output?.trim() == "ok"}")
    }

    private suspend fun scriptTripped(): Boolean =
        root("[ -f $GUARD_DIR/tripped ] && echo yes || echo no")?.output?.trim() == "yes"

    // ---- Magisk's own guard ----------------------------------------------------

    /** Magisk logs "* Safe mode triggered" in the boot that turned modules off. */
    private suspend fun magiskSafeModeThisBoot(): Boolean {
        val r = root(
            "{ logcat -d -b all 2>/dev/null; cat /cache/magisk.log /data/cache/magisk.log 2>/dev/null; } " +
                "| grep -c 'Safe mode triggered'"
        )
        return (r?.output?.trim()?.lineSequence()?.lastOrNull()?.trim()?.toIntOrNull() ?: 0) > 0
    }

    private suspend fun snapshotMagisk(context: Context) {
        val mods = root(
            "for m in /data/adb/modules/*; do [ -d \"\$m\" ] && [ ! -f \"\$m/disable\" ] && " +
                "[ ! -f \"\$m/remove\" ] && echo \"\${m##*/}\"; done; true"
        )?.output ?: return
        val ids = mods.lineSequence().map { it.trim() }.filter { validId(it) }.toSet()
        val zygisk = root("magisk --sqlite \"SELECT value FROM settings WHERE key='zygisk'\"")
            ?.output?.contains("value=1") == true
        prefs(context).edit()
            .putStringSet(SNAP_MODULES, ids)
            .putBoolean(SNAP_ZYGISK, zygisk)
            .apply()
    }

    // ---- Safe Mode the user asked for (SafeMode.kt) ------------------------------

    /** Remember what is on now: Magisk turns modules and Zygisk off in Safe Mode. */
    suspend fun beforeSafeMode(context: Context) = withContext(Dispatchers.IO) {
        if (engine(context) != Engine.MAGISK) return@withContext
        val p = prefs(context)
        // Still waiting to be turned back on after an earlier trip: those stay on the list,
        // next to whatever has been turned on by hand since.
        val waiting = scriptTripped() || p.getBoolean(TRIPPED_MAGISK, false)
        val mods = if (waiting) p.getStringSet(SNAP_MODULES, emptySet()).orEmpty().toSet() else emptySet()
        val zygisk = waiting && p.getBoolean(SNAP_ZYGISK, false)
        snapshotMagisk(context)
        p.edit()
            .putStringSet(SNAP_MODULES, p.getStringSet(SNAP_MODULES, emptySet()).orEmpty() + mods)
            .putBoolean(SNAP_ZYGISK, zygisk || p.getBoolean(SNAP_ZYGISK, false))
            .putBoolean(SAFE_MODE_ASKED, true)
            .apply()
    }

    fun safeModeCalledOff(context: Context) {
        prefs(context).edit().putBoolean(SAFE_MODE_ASKED, false).apply()
    }

    /** True when the modules are off because the user chose Safe Mode, not after failed boots. */
    fun safeModeWasChosen(context: Context): Boolean = prefs(context).getBoolean(SAFE_MODE_CHOSEN, false)

    /**
     * Sovereign can't run in Safe Mode, so this is noticed on the start after it: it was
     * asked for, Android has used it up, and something from the snapshot is now off.
     */
    private suspend fun noticeChosenSafeMode(context: Context) {
        val p = prefs(context)
        if (!p.getBoolean(SAFE_MODE_ASKED, false)) return
        val r = root("echo \"set=$(getprop persist.sys.safemode)\"; for m in /data/adb/modules/*; do " +
            "[ -f \"\$m/disable\" ] && echo \"off=\${m##*/}\"; done; " +
            "magisk --sqlite \"SELECT value FROM settings WHERE key='zygisk'\"; true")?.output ?: return
        val lines = r.lineSequence().map { it.trim() }.toList()
        if ("set=1" in lines || lines.none { it.startsWith("set=") }) return   // not restarted yet
        val had = p.getStringSet(SNAP_MODULES, emptySet()).orEmpty()
        val lost = lines.any { it.startsWith("off=") && it.removePrefix("off=") in had } ||
            (p.getBoolean(SNAP_ZYGISK, false) && "value=1" !in lines)
        val e = p.edit().putBoolean(SAFE_MODE_ASKED, false)
        if (lost) e.putBoolean(TRIPPED_MAGISK, true).putBoolean(SAFE_MODE_CHOSEN, true)
        e.apply()
    }

    private fun validId(id: String) = id.isNotEmpty() && Regex("^[A-Za-z0-9._-]+$").matches(id)

    // ---- recovery ----------------------------------------------------------------

    /**
     * Turn back on what the guard turned off. Script guard: exactly the modules it
     * recorded. Magisk: the modules (and Zygisk) on in the last healthy snapshot.
     * Takes effect at the next reboot. Returns true when the work went through.
     */
    suspend fun reEnable(context: Context): Boolean = withContext(Dispatchers.IO) {
        when (engine(context)) {
            Engine.KERNELSU, Engine.APATCH -> {
                val r = root(
                    "D=$GUARD_DIR; if [ -f \$D/disabled ]; then while read -r id; do " +
                        "case \"\$id\" in ''|*/*|.*) continue ;; esac; " +
                        "rm -f \"/data/adb/modules/\$id/disable\"; done < \$D/disabled; fi; " +
                        "rm -f \$D/disabled \$D/tripped; echo 0 > \$D/count; sync; echo ok"
                )
                r?.output?.trim()?.endsWith("ok") == true
            }
            Engine.MAGISK -> {
                if (scriptTripped()) {
                    val r = root(
                        "D=$GUARD_DIR; if [ -f \$D/disabled ]; then while read -r id; do " +
                            "case \"\$id\" in ''|*/*|.*) continue ;; esac; " +
                            "rm -f \"/data/adb/modules/\$id/disable\"; done < \$D/disabled; fi; " +
                            "[ -f \$D/zygisk_was_on ] && magisk --sqlite \"REPLACE INTO settings (key,value) VALUES('zygisk',1)\" >/dev/null; " +
                            "rm -f \$D/disabled \$D/tripped \$D/zygisk_was_on; echo 0 > \$D/count; sync; echo ok"
                    )
                    val ok = r?.output?.trim()?.endsWith("ok") == true
                    if (ok) prefs(context).edit().putBoolean(TRIPPED_MAGISK, false).putBoolean(SAFE_MODE_CHOSEN, false).apply()
                    return@withContext ok
                }
                val p = prefs(context)
                val ids = p.getStringSet(SNAP_MODULES, emptySet()).orEmpty().filter { validId(it) }
                val rm = ids.joinToString(" ") { "\"/data/adb/modules/$it/disable\"" }
                val zyg = if (p.getBoolean(SNAP_ZYGISK, false))
                    "magisk --sqlite \"REPLACE INTO settings (key,value) VALUES('zygisk',1)\" >/dev/null; " else ""
                val r = root((if (rm.isNotEmpty()) "rm -f $rm; " else "") + zyg + "sync; echo ok")
                val ok = r?.output?.trim()?.endsWith("ok") == true
                if (ok) p.edit().putBoolean(TRIPPED_MAGISK, false).putBoolean(SAFE_MODE_CHOSEN, false).apply()
                ok
            }
            else -> false
        }
    }

    /** App start: same as refresh(atBoot = false), off the main thread. */
    fun refreshInBackground(context: Context) {
        val app = context.applicationContext
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            refresh(app, atBoot = false)
            SafeMode.putAirplaneModeBack(app)
        }
    }

    /** Leave things as they are and stop showing the warning (Magisk only). */
    fun dismissMagisk(context: Context) {
        prefs(context).edit().putBoolean(TRIPPED_MAGISK, false).putBoolean(SAFE_MODE_CHOSEN, false).apply()
    }
}

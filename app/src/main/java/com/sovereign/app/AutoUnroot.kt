package com.sovereign.app

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Base64
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Auto-Unroot on Error for Magisk (Sovereign's bundled engine or Magisk itself).
 *
 * Stage 1 of the boot-script guard (EngineBootGuard) turns modules and Zygisk off
 * after 2 failed boots. If the phone still fails to boot [EngineBootGuard.UNROOT_FAILED_BOOTS]
 * times in a row, the guard script puts the stock init_boot (or boot) back on the
 * running slot, checks it, and restarts: the next boot has no root at all.
 *
 * A failing boot is no place to rebuild an image, so the app prepares everything
 * while the phone is healthy ([arm]):
 *   /data/adb/sovereign/bootguard/stock.img    the stock image, rebuilt from the
 *                                              original ramdisk Magisk keeps inside
 *                                              the patched one (Magisk's own
 *                                              uninstaller method, as Unroot uses)
 *   /data/adb/sovereign/bootguard/patched.img  the partition as it is now, to put
 *                                              back if the write fails its check
 *   /data/adb/sovereign/bootguard/unroot.conf  partition, slot and hashes the
 *                                              script checks before writing
 * The script writes only when the slot is the same and the partition still holds
 * exactly the image that was prepared; anything else and it leaves it alone.
 *
 * The rebuild runs as root with /data/adb/magisk/magiskboot (the engine's own,
 * right for the phone's CPU). After an unroot the script leaves a note in the
 * app's device-protected storage, readable without root, so the next boot can
 * tell the user what happened ([notifyIfUnrooted]).
 */
object AutoUnroot {
    private const val TAG = "SovAutoUnroot"
    const val DIR = "/data/adb/sovereign/bootguard"
    private const val MAGISKBOOT = "/data/adb/magisk/magiskboot"
    private const val PREF_ENABLED = "bootguard_autounroot_enabled"
    private const val MARK_NAME = "bootguard_unrooted"
    private const val NOTIF_ID = 0x50F2

    enum class Armed { ON, OFF, UNAVAILABLE }

    private fun prefs(context: Context) =
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)

    fun isEnabled(context: Context) = prefs(context).getBoolean(PREF_ENABLED, true)

    /** The note the guard script leaves after an unroot (device-protected storage). */
    private fun markFile(context: Context): File =
        File(context.createDeviceProtectedStorageContext().filesDir, MARK_NAME)

    private suspend fun root(cmd: String) = ForeignRoot.execute(cmd)

    private fun b64(s: String) = Base64.encodeToString(s.toByteArray(), Base64.NO_WRAP)

    /** Turn the feature on or off. Off removes the prepared images; on, the caller arms. */
    suspend fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(PREF_ENABLED, on).apply()
        if (!on) disarm()
    }

    suspend fun disarm() {
        root("rm -rf $DIR/unroot.conf $DIR/stock.img $DIR/patched.img $DIR/work; true")
    }

    /**
     * Make sure the stock image for the running slot is prepared and matches what
     * is on the partition now. Cheap when nothing changed (one hash of the
     * partition); rebuilds after a new patch, a re-root or a slot change.
     * Magisk engine only: the caller checks that.
     */
    suspend fun arm(context: Context): Armed = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext Armed.OFF
        try {
            val r = root(PREPARE_SCRIPT) ?: return@withContext Armed.UNAVAILABLE
            val lines = r.output.lineSequence().map { it.trim() }
            if (lines.any { it.startsWith("SOV_ARMED") }) return@withContext Armed.ON
            val ok = lines.firstOrNull { it.startsWith("SOV_OK ") }
            if (ok == null) {
                Log.w(TAG, "prepare failed: ${r.output.takeLast(300)}")
                return@withContext Armed.UNAVAILABLE
            }
            // SOV_OK <name> <partition> <slot> <patchedSha> <stockSha> <stockLen>
            val f = ok.split(Regex("\\s+"))
            if (f.size != 7) return@withContext Armed.UNAVAILABLE
            val (name, part, slot) = Triple(f[1], f[2], f[3])
            val (pSha, sSha, sLen) = Triple(f[4], f[5], f[6])
            val sha = Regex("^[0-9a-f]{64}$")
            if (name !in setOf("init_boot", "boot") ||
                !Regex("^/dev/block/by-name/(init_boot|boot)(_[ab])?$").matches(part) ||
                !Regex("^(_[ab])?$").matches(slot.removePrefix("-")) ||
                !sha.matches(pSha) || !sha.matches(sSha) || sLen.toLongOrNull() == null
            ) return@withContext Armed.UNAVAILABLE

            val mark = markFile(context)
            mark.parentFile?.mkdirs()
            val ctx = root("stat -c %C '${mark.parentFile!!.absolutePath}'")?.output?.trim()
                ?.lineSequence()?.lastOrNull()?.trim().orEmpty()
            val ctxOk = Regex("^u:object_r:[a-z_]+:s0(:c[0-9]+(,c[0-9]+)*)?$").matches(ctx)
            val conf = buildString {
                appendLine("# Written by the Sovereign app. Read by post-fs-data.d/sovereign_bootguard.sh.")
                appendLine("NAME='$name'")
                appendLine("PART='$part'")
                appendLine("SLOT='${slot.removePrefix("-")}'")
                appendLine("PATCHED_SHA='$pSha'")
                appendLine("STOCK_SHA='$sSha'")
                appendLine("STOCK_LEN='$sLen'")
                appendLine("ENABLED='1'")
                if (ctxOk) {
                    appendLine("MARK='${mark.absolutePath}'")
                    appendLine("MARK_UID='${android.os.Process.myUid()}'")
                    appendLine("MARK_CTX='$ctx'")
                }
            }
            val w = root(
                "echo ${b64(conf)} | base64 -d > $DIR/unroot.conf.new && chmod 0600 $DIR/unroot.conf.new && " +
                    "mv -f $DIR/unroot.conf.new $DIR/unroot.conf && " +
                    // A copy of the rooted image for the user, to flash again after an unroot.
                    "mkdir -p /sdcard/Sovereign/backups && cp $DIR/patched.img /sdcard/Sovereign/backups/patched_$name.img; " +
                    "sync; echo SOV_CONF_OK"
            )
            if (w?.output?.contains("SOV_CONF_OK") == true) {
                Log.i(TAG, "armed: $part")
                Armed.ON
            } else Armed.UNAVAILABLE
        } catch (e: Throwable) {
            Log.w(TAG, "arm failed: ${e.javaClass.simpleName}: ${e.message}")
            Armed.UNAVAILABLE
        }
    }

    /**
     * Runs as root. Finds the Magisk-patched init_boot/boot of the running slot and,
     * unless it is already prepared, rebuilds its stock image. Prints
     * "SOV_ARMED" (nothing to do), "SOV_OK ..." (prepared; the app writes the conf)
     * or "SOV_ERR <step>".
     */
    private val PREPARE_SCRIPT = """
        |D=$DIR; MB=$MAGISKBOOT
        |[ -x ${'$'}MB ] || { echo SOV_ERR no-magiskboot; exit 0; }
        |mkdir -p ${'$'}D && chmod 0700 ${'$'}D
        |S=${'$'}(getprop ro.boot.slot_suffix)
        |for name in init_boot boot; do
        |  P=/dev/block/by-name/${'$'}name${'$'}S
        |  [ -e "${'$'}P" ] || continue
        |  cur=${'$'}(sha256sum "${'$'}P" | cut -d' ' -f1)
        |  # Running rooted from this partition again: a past unroot no longer applies.
        |  if [ -f ${'$'}D/unroot.conf ] && grep -q "^PATCHED_SHA='${'$'}cur'${'$'}" ${'$'}D/unroot.conf && grep -q "^SLOT='${'$'}S'${'$'}" ${'$'}D/unroot.conf && [ -f ${'$'}D/stock.img ] && [ -f ${'$'}D/patched.img ]; then
        |    rm -f ${'$'}D/unrooted ${'$'}D/unroot_failed ${'$'}D/unroot_skipped
        |    echo SOV_ARMED ${'$'}name; exit 0
        |  fi
        |  W=${'$'}D/work; rm -rf ${'$'}W; mkdir -p ${'$'}W; cd ${'$'}W || { echo SOV_ERR workdir; exit 0; }
        |  dd if="${'$'}P" of=boot.img bs=4M 2>/dev/null || { echo SOV_ERR read; exit 0; }
        |  [ "${'$'}(sha256sum boot.img | cut -d' ' -f1)" = "${'$'}cur" ] || { echo SOV_ERR read-changed; exit 0; }
        |  if ! ${'$'}MB unpack boot.img >/dev/null 2>&1 || [ ! -f ramdisk.cpio ]; then cd /; rm -rf ${'$'}W; continue; fi
        |  ${'$'}MB cpio ramdisk.cpio test >/dev/null 2>&1; t=${'$'}?
        |  # 0 = stock, 1 = Magisk, anything else = patched by something we do not undo.
        |  if [ "${'$'}t" != 1 ]; then cd /; rm -rf ${'$'}W; continue; fi
        |  ${'$'}MB cpio ramdisk.cpio restore >/dev/null 2>&1 || { echo SOV_ERR restore; exit 0; }
        |  ${'$'}MB cpio ramdisk.cpio test >/dev/null 2>&1 || { echo SOV_ERR restore-check; exit 0; }
        |  ${'$'}MB cpio ramdisk.cpio "exists init" >/dev/null 2>&1 || rm -f ramdisk.cpio
        |  ${'$'}MB repack boot.img >/dev/null 2>&1 && [ -s new-boot.img ] || { echo SOV_ERR repack; exit 0; }
        |  len=${'$'}(stat -c %s new-boot.img); psz=${'$'}(blockdev --getsize64 "${'$'}P")
        |  [ -n "${'$'}len" ] && [ -n "${'$'}psz" ] && [ "${'$'}len" -le "${'$'}psz" ] || { echo SOV_ERR too-big; exit 0; }
        |  mv -f new-boot.img ${'$'}D/stock.img && mv -f boot.img ${'$'}D/patched.img || { echo SOV_ERR store; exit 0; }
        |  chmod 0600 ${'$'}D/stock.img ${'$'}D/patched.img
        |  cd /; rm -rf ${'$'}W ${'$'}D/unrooted ${'$'}D/unroot_failed ${'$'}D/unroot_skipped
        |  ssha=${'$'}(sha256sum ${'$'}D/stock.img | cut -d' ' -f1)
        |  echo "SOV_OK ${'$'}name ${'$'}P -${'$'}S ${'$'}cur ${'$'}ssha ${'$'}len"
        |  exit 0
        |done
        |echo SOV_ERR not-magisk
        |""".trimMargin()

    /** At boot: if the guard script unrooted the phone, tell the user once. */
    fun notifyIfUnrooted(context: Context) {
        val mark = markFile(context)
        if (!mark.isFile) return
        val conf = runCatching { mark.readText().trim() }.getOrDefault("")
        val name = if (conf.contains("init_boot")) "init_boot" else "boot"
        mark.renameTo(File(mark.parentFile, "$MARK_NAME.seen"))
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val tap = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(context, NOTIF_ID, tap,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val body = tr(R.string.bg_unrooted_body, name, "patched_$name.img")
        val n = NotificationCompat.Builder(context, BootloopGuard.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(tr(R.string.bg_unrooted_title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID, n)
    }
}

package com.sovereign.app

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * Proves a picked boot / init_boot image is this phone's own, by hash, when the
 * image itself doesn't say which phone it's for. Needs root; without root it
 * can't prove anything and returns null, so the patch screen keeps refusing.
 *
 * The picked file is accepted when its hash exactly matches one of:
 *  - the phone's own boot / init_boot, on either slot (first N bytes, N = file size,
 *    so a file shorter than the partition still matches);
 *  - the stock image Magisk recorded when it rooted the phone (SHA1= in the
 *    .backup/.magisk config inside the patched ramdisk now on the phone);
 *  - the stock copy Sovereign's boot guard keeps (/data/adb/sovereign/bootguard).
 *
 * Read-only: it copies partitions into the app's cache to read them, never writes one.
 */
object GenuineImageCheck {

    private val PARTS = listOf("init_boot_a", "init_boot_b", "boot_a", "boot_b", "init_boot", "boot")
    private const val GUARD = "/data/adb/sovereign/bootguard"

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun digest(alg: String, bytes: ByteArray) = hex(MessageDigest.getInstance(alg).digest(bytes))

    /** Where the match was found ("init_boot_b", "Magisk's stock record", ...), or null. */
    suspend fun matchesThisPhone(context: Context, bytes: ByteArray): String? {
        if (!RootShell.isRooted()) return null
        val sha256 = digest("SHA-256", bytes)
        val sha1 = digest("SHA-1", bytes)
        val n = bytes.size

        // 1. The phone's own partitions.
        for (p in PARTS) {
            val dev = "/dev/block/by-name/$p"
            val out = RootShell.execute("[ -e $dev ] && head -c $n $dev | sha256sum | cut -d' ' -f1")
            val got = out.lineSequence().map { it.trim() }.lastOrNull { it.length == 64 }
            if (got == sha256) return p
        }

        // 2. Sovereign's boot guard stock copy.
        val conf = RootShell.execute("cat $GUARD/unroot.conf 2>/dev/null")
        val stockSha = Regex("^STOCK_SHA='([0-9a-f]{64})'", RegexOption.MULTILINE).find(conf)?.groupValues?.get(1)
        if (stockSha != null && stockSha == sha256) return "bootguard"
        val guardSha = RootShell.execute("[ -f $GUARD/stock.img ] && head -c $n $GUARD/stock.img | sha256sum | cut -d' ' -f1")
            .lineSequence().map { it.trim() }.lastOrNull { it.length == 64 }
        if (guardSha == sha256) return "bootguard"

        // 3. The stock SHA1 Magisk recorded inside the patched image now on the phone.
        for (p in PARTS) {
            val rec = magiskStockSha1(context, p) ?: continue
            if (rec.equals(sha1, ignoreCase = true)) return "magisk:$p"
        }
        return null
    }

    /** SHA1= from .backup/.magisk in that partition's ramdisk, or null when it has none. */
    private suspend fun magiskStockSha1(context: Context, part: String): String? {
        val dev = "/dev/block/by-name/$part"
        val tmp = File(context.cacheDir, "genuine_$part.img")
        try {
            // Copy as root, then hand the file to the app: owner and SELinux label of the
            // cache folder, or the app can't read what root wrote.
            val f = tmp.absolutePath
            val dir = context.cacheDir.absolutePath
            val uid = android.os.Process.myUid()
            val ok = RootShell.execute(
                "[ -e $dev ] && cat $dev > '$f' && chown $uid:$uid '$f' && chmod 600 '$f' && " +
                    "chcon \"$(stat -c %C '$dir')\" '$f' && echo SOV_OK"
            )
            if (!ok.contains("SOV_OK") || !tmp.exists()) return null
            val img = tmp.readBytes()
            val header = BootImagePatcher.BootHeader.parse(img)
            val comp = header.section(img, BootImagePatcher.Section.RAMDISK)
            if (comp.isEmpty()) return null
            val raw = BootImagePatcher.RamdiskCodec.decompress(comp, BootImagePatcher.RamdiskCodec.detect(comp))
            val cfg = BootImagePatcher.CpioArchive.parse(raw).entries
                .firstOrNull { it.name.trimStart('/') == ".backup/.magisk" } ?: return null
            return Regex("^SHA1=([0-9a-fA-F]{40})", RegexOption.MULTILINE)
                .find(String(cfg.data, Charsets.US_ASCII))?.groupValues?.get(1)
        } catch (e: Throwable) {
            return null
        } finally {
            tmp.delete()
        }
    }
}

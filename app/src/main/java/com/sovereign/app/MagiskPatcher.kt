package com.sovereign.app

import android.content.Context
import java.io.File

/**
 * MagiskPatcher — patches a stock boot / init_boot image with Magisk's OWN engine,
 * bundled inside Sovereign (no separate Magisk app required).
 *
 * This does NOT reimplement Magisk. It invokes the `magiskboot` patcher binary
 * (shipped in jniLibs as libmagiskboot.so, extracted to the native-lib dir
 * so it is executable) with exactly the same argument sequence Magisk's own
 * assets/boot_patch.sh uses. The magisk / magiskinit / init-ld binaries are the
 * payload embedded into the ramdisk.
 *
 * These binaries are built from Sovereign's MODIFIED Magisk source: magisk and
 * magiskinit carry Sovereign's own manager package name so Sovereign itself grants
 * root (no separate Magisk app). See assets/magisk/NOTICE.txt + sovereign-fork.patch
 * for the GPL-3.0 attribution and the exact changes.
 *
 * magiskboot is the only binary EXECUTED here (patching needs no root). magisk,
 * magiskinit and init-ld are copied in only as DATA for magiskboot to compress /
 * embed.
 */
object MagiskPatcher {

    /** The bundled Magisk release. Keep in step with jniLibs + assets/magisk/NOTICE.txt. */
    const val MAGISK_VERSION = "v31.1"

    data class Result(val success: Boolean, val log: String, val outputFile: File?)

    private fun nativeDir(context: Context) = File(context.applicationInfo.nativeLibraryDir)

    private fun copyNative(nd: File, soName: String, dest: File) {
        File(nd, soName).copyTo(dest, overwrite = true)
    }

    /**
     * Run the bundled magiskboot (from the native-lib dir) with cwd = [workDir].
     * stderr is merged into stdout. Returns (exitCode, combinedOutput).
     */
    private fun magiskboot(context: Context, workDir: File, vararg args: String): Pair<Int, String> {
        val bin = File(nativeDir(context), "libmagiskboot.so")
        val pb = ProcessBuilder(listOf(bin.absolutePath) + args)
            .directory(workDir)
            .redirectErrorStream(true)
        pb.environment().apply {
            // Match boot_patch.sh defaults for a normal unlocked-bootloader patch.
            put("KEEPVERITY", "false")
            put("KEEPFORCEENCRYPT", "false")
            put("PATCHVBMETAFLAG", "false")
        }
        val proc = pb.start()
        // magiskboot closes stdout on exit, so reading to EOF then waiting is safe.
        val out = proc.inputStream.bufferedReader().use { it.readText() }
        val code = proc.waitFor()
        return code to out
    }

    private fun fail(log: StringBuilder, msg: String): Result {
        log.append("! ").append(msg).append('\n')
        return Result(false, log.toString(), null)
    }

    enum class Unpatch { RESTORED, NOT_PATCHED, UNSUPPORTED, ERROR }
    data class UnpatchResult(val outcome: Unpatch, val log: String, val outputFile: File?)

    /**
     * Undo a Magisk patch the way Magisk's own uninstaller.sh does when there is no
     * stock backup file: restore the original ramdisk from the copy Magisk keeps
     * inside the patched image (.backup/), then repack. Pure file work: nothing is
     * flashed. NOT_PATCHED / UNSUPPORTED mean the image must be left alone.
     */
    fun restoreStock(context: Context, patchedImage: File): UnpatchResult {
        val log = StringBuilder()
        fun done(o: Unpatch, f: File? = null) = UnpatchResult(o, log.toString(), f)
        val work = File(context.cacheDir, "magisk_unpatch")
        try {
            if (work.exists()) work.deleteRecursively()
            work.mkdirs()
            patchedImage.copyTo(File(work, "boot.img"), overwrite = true)
            val (uc, uout) = magiskboot(context, work, "unpack", "boot.img")
            log.append(uout)
            if (uc != 0) return done(Unpatch.ERROR)
            if (!File(work, "ramdisk.cpio").exists()) return done(Unpatch.NOT_PATCHED)
            when (magiskboot(context, work, "cpio", "ramdisk.cpio", "test").first) {
                0 -> return done(Unpatch.NOT_PATCHED)
                1 -> {}
                else -> return done(Unpatch.UNSUPPORTED)
            }
            val (rc, rout) = magiskboot(context, work, "cpio", "ramdisk.cpio", "restore")
            log.append(rout)
            if (rc != 0) return done(Unpatch.ERROR)
            // The restored ramdisk must now read as stock.
            if (magiskboot(context, work, "cpio", "ramdisk.cpio", "test").first != 0) return done(Unpatch.ERROR)
            // Stock image had no ramdisk of its own (Magisk made one): drop it, as uninstaller.sh does.
            if (magiskboot(context, work, "cpio", "ramdisk.cpio", "exists init").first != 0) {
                File(work, "ramdisk.cpio").delete()
            }
            val (pc, pout) = magiskboot(context, work, "repack", "boot.img")
            log.append(pout)
            val out = File(work, "new-boot.img")
            if (pc != 0 || !out.isFile || out.length() == 0L) return done(Unpatch.ERROR)
            val dest = File(context.cacheDir, "unrooted_boot.img")
            out.copyTo(dest, overwrite = true)
            return done(Unpatch.RESTORED, dest)
        } catch (e: Throwable) {
            log.append("! ").append(e.message).append('\n')
            return done(Unpatch.ERROR)
        } finally {
            try { work.deleteRecursively() } catch (_: Exception) {}
        }
    }

    /**
     * Patch [stockImage] (a stock init_boot.img / boot.img) and return the Magisk-
     * patched image as a file in cacheDir. Pure file work: nothing is flashed.
     */
    fun patch(context: Context, stockImage: File): Result {
        val log = StringBuilder()
        fun ui(s: String) { log.append(s).append('\n') }

        val nd = nativeDir(context)
        val work = File(context.cacheDir, "magisk_patch")
        try {
            if (work.exists()) work.deleteRecursively()
            work.mkdirs()

            // Stage the image under a fixed name; magiskboot repack keys off this.
            val boot = File(work, "boot.img")
            stockImage.copyTo(boot, overwrite = true)

            // Real Magisk payload binaries magiskboot needs present as DATA (not run):
            //   magisk     -> xz-compressed into overlay.d/sbin/magisk.xz
            //   init-ld    -> xz-compressed into overlay.d/sbin/init-ld.xz
            //   magiskinit -> added to the ramdisk as /init
            copyNative(nd, "libmagisk.so", File(work, "magisk"))
            copyNative(nd, "libinit-ld.so", File(work, "init-ld"))
            copyNative(nd, "libmagiskinit.so", File(work, "magiskinit"))

            // ---- Unpack -------------------------------------------------------
            ui("- Unpacking boot image")
            val (uc, uout) = magiskboot(context, work, "unpack", "boot.img")
            log.append(uout)
            // 0 = ok, 3 = vendor_boot (handled the same way below).
            if (uc != 0 && uc != 3) return fail(log, "Unable to unpack boot image (exit $uc)")

            // ---- Locate ramdisk & check status --------------------------------
            val ramName = listOf(
                "ramdisk.cpio",
                "vendor_ramdisk/init_boot.cpio",
                "vendor_ramdisk/ramdisk.cpio"
            ).firstOrNull { File(work, it).exists() }

            var skipBackup = false
            val workingRamdisk: String
            if (ramName != null) {
                workingRamdisk = ramName
                ui("- Checking ramdisk status")
                val (st, _) = magiskboot(context, work, "cpio", workingRamdisk, "test")
                when (st) {
                    0 -> ui("- Stock boot image detected")
                    1 -> {
                        ui("- Already Magisk-patched — restoring to stock first")
                        magiskboot(
                            context, work, "cpio", workingRamdisk,
                            "extract .backup/.magisk config.orig",
                            "restore"
                        )
                    }
                    2 -> return fail(
                        log,
                        "Boot image was patched by an unsupported program — " +
                            "pick a clean STOCK init_boot instead"
                    )
                    else -> {}
                }
            } else {
                // No ramdisk (legacy SAR / some A13 GKIs): build one from scratch.
                workingRamdisk = "ramdisk.cpio"
                skipBackup = true
                ui("- No ramdisk found; creating a fresh one")
            }

            // SHA1 of the stock image, stored in config so Magisk can detect stock.
            val (_, shaOut) = magiskboot(context, work, "sha1", "boot.img")
            val sha1 = shaOut.lines().map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: ""

            // Keep the untouched ramdisk for the "backup" command.
            val ramFile = File(work, workingRamdisk)
            if (ramFile.exists()) ramFile.copyTo(File(work, "ramdisk.cpio.orig"), overwrite = true)

            // ---- Ramdisk patches ---------------------------------------------
            ui("- Patching ramdisk")
            magiskboot(context, work, "compress=xz", "magisk", "magisk.xz")
            magiskboot(context, work, "compress=xz", "init-ld", "init-ld.xz")

            val config = buildString {
                append("KEEPVERITY=false\n")
                append("KEEPFORCEENCRYPT=false\n")
                append("RECOVERYMODE=false\n")
                append("VENDORBOOT=false\n")
                if (sha1.isNotEmpty()) append("SHA1=").append(sha1).append('\n')
            }
            File(work, "config").writeText(config)

            val cpioArgs = mutableListOf(
                "cpio", workingRamdisk,
                "add 0750 init magiskinit",
                "mkdir 0750 overlay.d",
                "mkdir 0750 overlay.d/sbin",
                "add 0644 overlay.d/sbin/magisk.xz magisk.xz",
                "add 0644 overlay.d/sbin/init-ld.xz init-ld.xz",
                "patch"
            )
            if (!skipBackup) cpioArgs.add("backup ramdisk.cpio.orig")
            cpioArgs.add("mkdir 000 .backup")
            cpioArgs.add("add 000 .backup/.magisk config")

            val (pc, pout) = magiskboot(context, work, *cpioArgs.toTypedArray())
            log.append(pout)
            if (pc != 0) return fail(log, "Unable to patch ramdisk (exit $pc)")

            // ---- Kernel patches ----------------------------------------------
            // init_boot has no kernel, so this is skipped on Pixel. If a kernel is
            // present (boot.img), apply Magisk's Samsung patches — no-ops elsewhere.
            if (File(work, "kernel").exists()) {
                magiskboot(
                    context, work, "hexpatch", "kernel",
                    "49010054011440B93FA00F71E9000054010840B93FA00F7189000054001840B91FA00F7188010054",
                    "A1020054011440B93FA00F7140020054010840B93FA00F71E0010054001840B91FA00F7181010054"
                )
                magiskboot(context, work, "hexpatch", "kernel", "821B8012", "E2FF8F12")
                magiskboot(
                    context, work, "hexpatch", "kernel",
                    "70726F63615F636F6E66696700", "70726F63615F6D616769736B00"
                )
            }

            // ---- Repack -------------------------------------------------------
            ui("- Repacking boot image")
            val (rc, rout) = magiskboot(context, work, "repack", "boot.img")
            log.append(rout)
            if (rc != 0) return fail(log, "Unable to repack boot image (exit $rc)")

            val newBoot = File(work, "new-boot.img")
            if (!newBoot.exists() || newBoot.length() == 0L)
                return fail(log, "Repack succeeded but new-boot.img is missing")

            val outFile = File(context.cacheDir, "magisk_patched_init_boot.img")
            newBoot.copyTo(outFile, overwrite = true)
            ui("- Done: ${outFile.length()} bytes (Magisk $MAGISK_VERSION engine)")

            return Result(true, log.toString(), outFile)
        } catch (e: Throwable) {
            return fail(log, "Magisk patch error: ${e.message}")
        } finally {
            // Drop the heavy staged image; keep the rest for troubleshooting.
            try { File(work, "boot.img").delete() } catch (_: Exception) {}
        }
    }
}

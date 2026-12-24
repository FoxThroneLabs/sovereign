package com.sovereign.app

import android.content.Context
import java.io.File

/**
 * ApatchPatcher — patches a stock boot.img with the APatch / KernelPatch engine,
 * bundled inside Sovereign (no separate APatch app required).
 *
 * This is the KERNEL-PATCH method (vs the ramdisk method in MagiskPatcher). On a
 * modern device (Pixel 7 "panther") root for this method lives in the KERNEL,
 * which ships inside boot.img — NOT init_boot.img. So this patches boot.img.
 *
 * Flow mirrors APatch's own bootimg patch (apd / BootPatch):
 *   1. magiskboot unpack boot.img            -> extracts `kernel`
 *   2. kptools -p -i kernel -s <skey>         -> prepends kpimg + sets the SuperKey
 *              -k kpimg -o kernel.patched
 *   3. replace kernel with kernel.patched
 *   4. magiskboot repack boot.img             -> new-boot.img
 *
 * We REUSE the already-bundled magiskboot (libmagiskboot.so) for unpack/repack —
 * it is a generic Android boot-image tool, used here only to split and rejoin the
 * image. The APatch-specific work is kptools + kpimg.
 *
 * Binaries / payload (see assets/apatch/NOTICE.txt for GPL-3.0 attribution):
 *   libkptools.so     jniLibs  — the kptools host patcher (EXECUTED; no root needed)
 *   assets/apatch/kpimg        — the KernelPatch payload image (DATA, embedded by kptools)
 *
 * KernelPatch & APatch are GPL-3.0 by bmax121. Sovereign bundles the upstream
 * release artifacts unmodified and only invokes them; it does not fork them.
 *
 * Nothing is ever flashed here. This produces a file only.
 */
object ApatchPatcher {

    /** The bundled APatch/KernelPatch release. Keep in step with jniLibs + assets/apatch/NOTICE.txt. */
    const val APATCH_VERSION = "0.14.0"

    /** Conservative kernel-version window KernelPatch is known to patch cleanly. */
    const val MIN_KERNEL_MAJOR_MINOR = 3.18
    const val MAX_KERNEL_MAJOR_MINOR = 6.60

    data class Result(val success: Boolean, val log: String, val outputFile: File?)

    private fun nativeDir(context: Context) = File(context.applicationInfo.nativeLibraryDir)

    private fun kptoolsBin(context: Context) = File(nativeDir(context), "libkptools.so")
    private fun magiskbootBin(context: Context) = File(nativeDir(context), "libmagiskboot.so")

    /**
     * True only when BOTH the kptools binary and the kpimg payload are present.
     * The UI uses this to gray out the kernel-patch method until the engine ships.
     */
    fun isEngineAvailable(context: Context): Boolean {
        val hasKptools = kptoolsBin(context).exists() && kptoolsBin(context).canExecute()
        val hasMagiskboot = magiskbootBin(context).exists()
        val hasKpimg = try {
            context.assets.open(KPIMG_ASSET).use { it.read() >= 0 }
        } catch (_: Exception) { false }
        return hasKptools && hasMagiskboot && hasKpimg
    }

    private const val KPIMG_ASSET = "apatch/kpimg"
    private const val PREFS = "sovereign_prefs"
    private const val SUPERKEY_PREF = "apatch_superkey"

    /**
     * Return this install's KernelPatch SuperKey, creating a strong random one on first
     * use and persisting it. Never shown to the user. This is the credential Sovereign
     * will also use for SuperCalls, so it must stay stable for the life of the install.
     */
    fun getOrCreateSuperKey(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(SUPERKEY_PREF, null)?.let { if (it.isNotEmpty()) return it }
        val bytes = ByteArray(24)
        java.security.SecureRandom().nextBytes(bytes)
        val key = "sk_" + bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(SUPERKEY_PREF, key).apply()
        return key
    }

    /** Run a bundled native tool (cwd = [workDir]); stderr merged. Returns (exit, output). */
    private fun run(context: Context, bin: File, workDir: File, vararg args: String): Pair<Int, String> {
        val pb = ProcessBuilder(listOf(bin.absolutePath) + args)
            .directory(workDir)
            .redirectErrorStream(true)
        pb.environment().apply {
            put("KEEPVERITY", "false")
            put("KEEPFORCEENCRYPT", "false")
            put("PATCHVBMETAFLAG", "false")
        }
        val proc = pb.start()
        val out = proc.inputStream.bufferedReader().use { it.readText() }
        val code = proc.waitFor()
        return code to out
    }

    private fun fail(log: StringBuilder, msg: String): Result {
        log.append("! ").append(msg).append('\n')
        return Result(false, log.toString(), null)
    }

    /**
     * Patch [stockImage] (a stock boot.img) with KernelPatch and return the patched
     * image as a file in cacheDir. Pure file work: nothing is flashed.
     *
     * The SuperKey (KernelPatch's root credential) is NOT asked of the user. Sovereign
     * generates a strong, random, per-install key once (getOrCreateSuperKey), stores it,
     * reuses it on every patch, and later uses it for SuperCalls — so root "just works"
     * with no password step, like Magisk. The key is written only to kptools' argument
     * list for this one process and is scrubbed from all logs.
     */
    fun patch(context: Context, stockImage: File): Result {
        val log = StringBuilder()
        fun ui(s: String) { log.append(s).append('\n') }

        if (!isEngineAvailable(context)) {
            return fail(log, "KernelPatch engine is not bundled in this build yet.")
        }
        val superKey = getOrCreateSuperKey(context)

        val kptools = kptoolsBin(context)
        val magiskboot = magiskbootBin(context)
        val work = File(context.cacheDir, "apatch_patch")
        try {
            if (work.exists()) work.deleteRecursively()
            work.mkdirs()

            // Stage the image and the kpimg payload.
            val boot = File(work, "boot.img")
            stockImage.copyTo(boot, overwrite = true)
            val kpimg = File(work, "kpimg")
            context.assets.open(KPIMG_ASSET).use { input ->
                kpimg.outputStream().use { input.copyTo(it) }
            }

            // ---- Unpack -------------------------------------------------------
            ui("- Unpacking boot image")
            val (uc, uout) = run(context, magiskboot, work, "unpack", "boot.img")
            log.append(uout)
            if (uc != 0 && uc != 3) return fail(log, "Unable to unpack boot image (exit $uc)")

            val kernel = File(work, "kernel")
            if (!kernel.exists() || kernel.length() == 0L) {
                return fail(
                    log,
                    "No kernel found in this image. Kernel patching needs boot.img " +
                        "(which holds the kernel) — not init_boot.img."
                )
            }

            // ---- KernelPatch --------------------------------------------------
            ui("- Patching kernel with KernelPatch $APATCH_VERSION")
            val patched = File(work, "kernel.patched")
            val (kc, kout) = run(
                context, kptools, work,
                "-p",
                "-i", "kernel",
                "-s", superKey,
                "-k", "kpimg",
                "-o", "kernel.patched"
            )
            // Do NOT append kout verbatim — it can echo the -s SuperKey. Scrub it.
            log.append(scrubSuperKey(kout, superKey))
            if (kc != 0 || !patched.exists() || patched.length() == 0L) {
                return fail(log, "kptools failed to patch the kernel (exit $kc)")
            }
            patched.copyTo(kernel, overwrite = true)

            // ---- Repack -------------------------------------------------------
            ui("- Repacking boot image")
            val (rc, rout) = run(context, magiskboot, work, "repack", "boot.img")
            log.append(rout)
            if (rc != 0) return fail(log, "Unable to repack boot image (exit $rc)")

            val newBoot = File(work, "new-boot.img")
            if (!newBoot.exists() || newBoot.length() == 0L)
                return fail(log, "Repack succeeded but new-boot.img is missing")

            val outFile = File(context.cacheDir, "apatch_patched_boot.img")
            newBoot.copyTo(outFile, overwrite = true)
            ui("- Done: ${outFile.length()} bytes (KernelPatch $APATCH_VERSION engine)")

            return Result(true, log.toString(), outFile)
        } catch (e: Throwable) {
            return fail(log, "KernelPatch error: ${e.message}")
        } finally {
            try { File(work, "boot.img").delete() } catch (_: Exception) {}
            try { File(work, "kpimg").delete() } catch (_: Exception) {}
        }
    }

    /** Replace any occurrence of the SuperKey in tool output so it never reaches the log/UI. */
    private fun scrubSuperKey(out: String, superKey: String): String =
        if (superKey.isEmpty()) out else out.replace(superKey, "********")
}

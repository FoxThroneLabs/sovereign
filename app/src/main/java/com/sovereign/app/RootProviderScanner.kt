// FILE: RootProviderScanner.kt
//
// Identify which root provider (if any) has patched a boot image, by reading the
// image itself rather than probing installed apps/daemons — the flashed image is
// the source of truth for the boot chain, which is exactly where roots conflict.
//
// Two surfaces are scanned, because different providers live in different places
// on a Pixel-7-class device:
//   * init_boot RAMDISK  -> ramdisk-based roots: Sovereign, Magisk
//   * boot.img  KERNEL   -> kernel-based  roots: KernelSU, APatch
//
// Reuses BootImagePatcher's proven header/decompress/CPIO internals (same module,
// internal visibility). Pure (ByteArray in, result out) so it is JVM-unit-testable;
// the UI layer supplies the bytes (a file the user picked, or a live partition dump
// obtained through the daemon's root).
package com.sovereign.app

import java.io.File

object RootProviderScanner {

    enum class Provider { SOVEREIGN, MAGISK, KERNELSU, APATCH }

    /** DEFINITE = unambiguous marker; LIKELY = strong but not conclusive. */
    enum class Confidence { DEFINITE, LIKELY }

    data class Detection(
        val provider: Provider,
        val confidence: Confidence,
        val evidence: List<String>
    )

    data class ScanResult(
        val detections: List<Detection>,
        val notes: List<String>
    ) {
        val sovereignPresent: Boolean get() = detections.any { it.provider == Provider.SOVEREIGN }
        /** Foreign = any non-Sovereign root sharing the boot chain = a conflict risk. */
        val foreignRoots: List<Detection> get() = detections.filter { it.provider != Provider.SOVEREIGN }
        val conflict: Boolean get() = foreignRoots.isNotEmpty()
        val clean: Boolean get() = detections.isEmpty()

        fun summary(): String = when {
            clean -> tr(R.string.rps_no_known_root_provider_detected_image)
            else -> detections.joinToString("; ") {
                "${it.provider} (${it.confidence})" +
                    if (it.evidence.isNotEmpty()) " — ${it.evidence.first()}" else ""
            }
        }
    }

    // ------------------------------------------------------------------
    // Public entry points
    // ------------------------------------------------------------------

    /** Scan whichever images are available. Pass the device's init_boot and/or boot. */
    fun scan(initBoot: ByteArray?, boot: ByteArray?): ScanResult {
        val dets = mutableListOf<Detection>()
        val notes = mutableListOf<String>()

        initBoot?.let { runCatching { dets += scanRamdiskImage(it) }
            .onFailure { notes += tr(R.string.rps_init_boot_not_a_readable_boot, it.message) } }
        boot?.let {
            runCatching { dets += scanKernelImage(it) }
                .onFailure { notes += tr(R.string.rps_boot_kernel_not_readable, it.message) }
            // Some devices keep the ramdisk in boot.img (no separate init_boot); scan it too.
            runCatching { dets += scanRamdiskImage(it) }.getOrNull()
        }
        if (initBoot == null && boot == null) notes += "No images supplied."

        // Collapse duplicates (same provider from >1 surface): keep highest confidence,
        // merge evidence.
        val merged = dets.groupBy { it.provider }.map { (prov, list) ->
            Detection(
                prov,
                if (list.any { it.confidence == Confidence.DEFINITE }) Confidence.DEFINITE else Confidence.LIKELY,
                list.flatMap { it.evidence }.distinct()
            )
        }
        return ScanResult(merged, notes)
    }

    fun scanFiles(initBoot: File?, boot: File?): ScanResult =
        scan(initBoot?.readBytes(), boot?.readBytes())

    // ------------------------------------------------------------------
    // Ramdisk-based providers (Sovereign, Magisk)
    // ------------------------------------------------------------------
    private fun scanRamdiskImage(image: ByteArray): List<Detection> {
        val header = BootImagePatcher.BootHeader.parse(image)
        val ramdisk = header.section(image, BootImagePatcher.Section.RAMDISK)
        if (ramdisk.isEmpty()) return emptyList()
        val raw = BootImagePatcher.RamdiskCodec.decompress(
            ramdisk, BootImagePatcher.RamdiskCodec.detect(ramdisk)
        )
        val cpio = BootImagePatcher.CpioArchive.parse(raw)
        val names = cpio.entries.map { it.name }.toHashSet()
        val out = mutableListOf<Detection>()

        // --- Sovereign ---
        run {
            val ev = mutableListOf<String>()
            if ("init.real" in names) ev += "/init.real present (stock init preserved)"
            val initData = cpio.get("init")?.data
            if (initData != null && (containsAscii(initData, "sovereignd") ||
                    containsAscii(initData, "/dev/sovereign"))) ev += "sovereignd markers in /init"
            if (ev.isNotEmpty()) {
                val conf = if ("init.real" in names && ev.size >= 2) Confidence.DEFINITE else Confidence.LIKELY
                out += Detection(Provider.SOVEREIGN, conf, ev)
            }
        }

        // --- Magisk ---
        run {
            val ev = mutableListOf<String>()
            if (names.any { it == "overlay.d" || it.startsWith("overlay.d/") }) ev += "overlay.d in ramdisk"
            if (names.any { it == ".backup" || it.startsWith(".backup/") }) ev += ".backup/ of original init"
            if (names.any { it.contains("magisk", ignoreCase = true) }) ev += "magisk entry in ramdisk"
            val initData = cpio.get("init")?.data
            if (initData != null && (containsAscii(initData, "MAGISK") || containsAscii(initData, "magiskinit")))
                ev += "magiskinit as /init"
            if (ev.isNotEmpty()) {
                val definite = ev.any { it.startsWith(".backup") || it.startsWith("overlay.d") || it == "magiskinit as /init" }
                out += Detection(Provider.MAGISK, if (definite) Confidence.DEFINITE else Confidence.LIKELY, ev)
            }
        }
        return out
    }

    // ------------------------------------------------------------------
    // Kernel-based providers (KernelSU, APatch)
    // ------------------------------------------------------------------
    private fun scanKernelImage(image: ByteArray): List<Detection> {
        val header = BootImagePatcher.BootHeader.parse(image)
        val kernel = header.section(image, BootImagePatcher.Section.KERNEL)
        if (kernel.isEmpty()) return emptyList()
        // arm64 GKI kernels are usually a raw Image; search raw first, and if the
        // kernel is itself gz/lz4-compressed, search the decompressed bytes too.
        val haystacks = mutableListOf(kernel)
        runCatching {
            val fmt = BootImagePatcher.RamdiskCodec.detect(kernel)
            if (fmt != BootImagePatcher.RamdiskFormat.NONE)
                haystacks += BootImagePatcher.RamdiskCodec.decompress(kernel, fmt)
        }
        val out = mutableListOf<Detection>()

        fun anyContains(vararg needles: String): String? {
            for (h in haystacks) for (n in needles) if (containsAscii(h, n)) return n
            return null
        }

        anyContains("KernelSU")?.let { out += Detection(Provider.KERNELSU, Confidence.DEFINITE, listOf("'$it' string in kernel")) }
        anyContains("KernelPatch", "APatch", "kpatch", "kpimg")?.let {
            // Sovereign's kernel-patch method writes this app into KernelPatch's
            // trusted-manager table (ApatchPatcher.trustThisApp): that is our root.
            out += if (anyContains(BuildConfig.APPLICATION_ID + "\u0000") != null)
                Detection(Provider.SOVEREIGN, Confidence.DEFINITE, listOf("KernelPatch trusting ${BuildConfig.APPLICATION_ID}"))
            else
                Detection(Provider.APATCH, Confidence.DEFINITE, listOf("'$it' string in kernel"))
        }
        return out
    }

    // ------------------------------------------------------------------
    // Byte-level ASCII substring search (no decoding; works on binary).
    // ------------------------------------------------------------------
    internal fun containsAscii(haystack: ByteArray, needle: String): Boolean {
        val n = needle.toByteArray(Charsets.US_ASCII)
        if (n.isEmpty() || haystack.size < n.size) return false
        val last = haystack.size - n.size
        outer@ for (i in 0..last) {
            for (j in n.indices) if (haystack[i + j] != n[j]) continue@outer
            return true
        }
        return false
    }
}

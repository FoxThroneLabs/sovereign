// FILE: BootImagePatcher.kt — full replacement (Phase 3 AVB-audit fix, 2026-10-24).
// Select-all + paste over the whole file.
package com.sovereign.app

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * BootImagePatcher — Sovereign's own boot / init_boot image patcher.
 *
 * The full patch pipeline in pure Kotlin/JVM (no native tools, no magiskboot):
 *   1. Parses boot image headers v0-v2 (boot.img) and v3/v4 (boot.img / init_boot.img).
 *   2. Extracts the ramdisk and decompresses it. Supported compression: gzip and
 *      LZ4-legacy framing (what Pixel ramdisks use). xz / zstd ramdisks are detected
 *      and refused with a clear error rather than silently mangled.
 *   3. Reads and rewrites the ramdisk as a CPIO (newc) archive: files can be
 *      injected, replaced, or removed, with modes/owners preserved for kept entries.
 *   4. Recompresses and rebuilds the image with an updated header (v0-v2 get a fresh
 *      SHA-1 id per the mkbootimg spec; a v4 boot signature, if present, is dropped
 *      and logged — rooted/unlocked devices do not require it).
 *   5. AVB: if the input carries a stock AVB trailer (a vbmeta blob followed by a
 *      64-byte AVB footer), the trailer is DETECTED, LOGGED, and DROPPED. It is
 *      never carried across: the stock vbmeta hashes the pre-patch payload, so
 *      "preserving" it over a modified image was never cryptographically coherent.
 *      Sovereign output is payload-only and boots under unlocked-bootloader
 *      (orange state) rules — the same shape this device ran on for a week on
 *      another patcher's output. (Earlier versions of this file claimed the
 *      footer was preserved; that claim was false — the old AvbFooter model
 *      never matched a real AVB image. Corrected 2026-10-24, Phase 3 audit.)
 *   6. Size guard: when the caller supplies PatchOptions.maxOutputSize (the target
 *      partition size), patch() refuses to write an output that would not fit,
 *      and logs the headroom when it does.
 *   7. Verifies the output by re-parsing it before reporting success.
 *
 * What this does NOT contain: a root payload. The patcher is the forge; the payload
 * (what gets injected — e.g. the future Alpha Core daemon files) is supplied by the
 * caller via [PatchOptions.filesToInject]. Modifying an image works today; making
 * a bootable *rooted* image additionally requires a payload to inject.
 *
 * Safety: the input file is never modified. Output goes to a separate file.
 */
object BootImagePatcher {

    class PatcherException(message: String) : Exception(message)

    // ------------------------------------------------------------------
    // Public model
    // ------------------------------------------------------------------

    data class PatchOptions(
        /** Ramdisk path (e.g. "overlay.d/sovereign.rc") -> raw bytes to add or replace. */
        val filesToInject: Map<String, ByteArray> = emptyMap(),
        /** Full mode (incl. file-type bits are forced to regular) per injected path; default 0100644. */
        val fileModes: Map<String, Int> = emptyMap(),
        /** Ramdisk paths to remove. */
        val filesToRemove: Set<String> = emptySet(),
        /** If non-null, replaces the kernel cmdline stored in the header. */
        val newCmdline: String? = null,
        /** Strip androidboot.veritymode / androidboot.verifyatboot tokens from the cmdline. */
        val stripVerityTokens: Boolean = false,
        /**
         * Target partition size in bytes (e.g. 8 MiB for Pixel init_boot).
         * When > 0, patch() refuses to write an output larger than this.
         * 0 = no budget supplied; the output size is logged but not enforced.
         */
        val maxOutputSize: Int = 0
    )

    data class PatchResult(
        val success: Boolean,
        val outputFile: File?,
        val headerVersion: Int,
        val wasInitBoot: Boolean,
        val ramdiskFormat: String,
        val entriesBefore: Int,
        val entriesAfter: Int,
        val log: String
    )

    // ------------------------------------------------------------------
    // Entry points
    // ------------------------------------------------------------------

    fun patch(input: File, output: File, options: PatchOptions): PatchResult {
        val lines = mutableListOf<String>()
        fun log(m: String) { lines += m }

        if (!input.exists()) throw PatcherException("Input image not found: ${input.path}")
        val original = input.readBytes()
        log("Read ${original.size} bytes from ${input.name}")

        // The stock AVB trailer is detected only so its loss is explicit in the
        // log. It is never carried into the output — see the class KDoc.
        val image = original
        val trailer = AvbTrailer.detect(original)
        if (trailer != null) {
            log("Stock AVB trailer detected: vbmeta ${trailer.vbmetaSize} bytes at offset " +
                    "${trailer.vbmetaOffset} + 64-byte AVB footer — DROPPED. Sovereign images are " +
                    "payload-only: the stock vbmeta hashes the pre-patch payload and cannot survive " +
                    "a modification. Output boots under unlocked-bootloader (orange state) rules.")
        }

        val header = BootHeader.parse(image)
        log("Header v${header.headerVersion}, page ${header.pageSize}, kernel ${header.kernelSize}, ramdisk ${header.ramdiskSize}")
        if (header.headerVersion >= 3 && header.kernelSize == 0) log("init_boot-style image (ramdisk only)")

        val compressed = header.section(image, Section.RAMDISK)
        val format = RamdiskCodec.detect(compressed)
        log("Ramdisk compression: $format")
        val raw = RamdiskCodec.decompress(compressed, format)

        val cpio = CpioArchive.parse(raw)
        val entriesBefore = cpio.entries.size
        log("Ramdisk entries: $entriesBefore")

        for (path in options.filesToRemove) {
            if (cpio.remove(path)) log("Removed: $path")
        }
        for ((path, bytes) in options.filesToInject) {
            cpio.addOrReplace(path, bytes, options.fileModes[path] ?: 0x81A4) // 0100644
            log("Injected: $path (${bytes.size} bytes)")
        }

        var cmdline = header.cmdline
        if (options.stripVerityTokens) {
            cmdline = cmdline.split(' ').filter {
                !it.startsWith("androidboot.veritymode") && !it.startsWith("androidboot.verifyatboot")
            }.joinToString(" ")
            log("Stripped verity tokens from cmdline")
        }
        if (options.newCmdline != null) {
            cmdline = options.newCmdline
            log("Cmdline replaced")
        }

        val newCompressed = RamdiskCodec.compress(cpio.toBytes(), format)
        log("New ramdisk compressed size: ${newCompressed.size} (was ${compressed.size})")

        val rebuilt = header.rebuild(image, newCompressed, cmdline)
        if (header.headerVersion >= 4) log("Note: v4 boot signature section dropped (not required on unlocked devices)")

        if (options.maxOutputSize > 0) {
            if (rebuilt.size > options.maxOutputSize) {
                throw PatcherException(
                    "Output would be ${rebuilt.size} bytes — exceeds the target partition budget " +
                            "of ${options.maxOutputSize} bytes. Refusing to write an image that cannot fit."
                )
            }
            log("Size guard: output ${rebuilt.size} bytes of ${options.maxOutputSize} budget " +
                    "(${options.maxOutputSize - rebuilt.size} bytes headroom)")
        } else {
            log("Size guard: no partition budget supplied (maxOutputSize = 0) — output is " +
                    "${rebuilt.size} bytes; the caller is responsible for the partition fit")
        }

        output.parentFile?.mkdirs()
        output.writeBytes(rebuilt)
        log("Wrote ${rebuilt.size} bytes to ${output.path}")

        // Verify by full re-parse of what we just wrote. The output is
        // payload-only by construction, so it is parsed directly.
        val checkHeader = BootHeader.parse(rebuilt)
        val checkRamdisk = checkHeader.section(rebuilt, Section.RAMDISK)
        val checkCpio = CpioArchive.parse(RamdiskCodec.decompress(checkRamdisk, RamdiskCodec.detect(checkRamdisk)))
        for (path in options.filesToInject.keys) {
            if (checkCpio.get(path) == null) throw PatcherException("Verification failed: $path missing after rebuild")
        }
        for (path in options.filesToRemove) {
            if (checkCpio.get(path) != null) throw PatcherException("Verification failed: $path still present after rebuild")
        }
        log("Verification passed — output re-parses with ${checkCpio.entries.size} entries")

        return PatchResult(
            success = true,
            outputFile = output,
            headerVersion = header.headerVersion,
            wasInitBoot = header.headerVersion >= 3 && header.kernelSize == 0,
            ramdiskFormat = format.name,
            entriesBefore = entriesBefore,
            entriesAfter = checkCpio.entries.size,
            log = lines.joinToString("\n")
        )
    }

    /** Parse + decompress + archive-read only. Safe smoke test for the Patch Boot screen. */
    fun testRoundTrip(input: File): String {
        val bytes = input.readBytes()
        val header = BootHeader.parse(bytes)
        val ramdisk = header.section(bytes, Section.RAMDISK)
        val format = RamdiskCodec.detect(ramdisk)
        val cpio = CpioArchive.parse(RamdiskCodec.decompress(ramdisk, format))
        val base = "OK — header v${header.headerVersion}, ramdisk $format, ${cpio.entries.size} entries"
        val trailer = AvbTrailer.detect(bytes)
        return if (trailer != null)
            "$base, stock AVB trailer present (vbmeta ${trailer.vbmetaSize} bytes — dropped on patch)"
        else base
    }

    /**
     * Root patch (attempt-60 recipe, pure Kotlin): rename stock /init to
     * /init.real (byte-identical fail-safe handoff) and inject [sovereignInit]
     * as /init (mode 0755). Output is payload-only (AVB dropped) — boots on an
     * unlocked (orange) bootloader. Internal for now; the final app surface
     * picks the output format.
     */
    /** Re-compress the ramdisk to [newFormatName] ("GZIP"/"LZ4_LEGACY") leaving
     *  its contents byte-identical. For isolating the ramdisk-format question. */
    internal fun recompressRamdisk(input: File, output: File, newFormatName: String): String {
        val log = StringBuilder()
        val image = input.readBytes()
        val header = BootHeader.parse(image)
        val comp = header.section(image, Section.RAMDISK)
        val inFmt = RamdiskCodec.detect(comp)
        val raw = RamdiskCodec.decompress(comp, inFmt)
        log.appendLine("in : ${image.size} B, ramdisk $inFmt -> ${raw.size} B raw")
        val outFmt = RamdiskFormat.valueOf(newFormatName)
        val newComp = RamdiskCodec.compress(raw, outFmt)
        val rebuilt = header.rebuild(image, newComp, header.cmdline)
        output.parentFile?.mkdirs(); output.writeBytes(rebuilt)
        val v = BootHeader.parse(rebuilt)
        val vComp = v.section(rebuilt, Section.RAMDISK)
        val vraw = RamdiskCodec.decompress(vComp, RamdiskCodec.detect(vComp))
        if (!vraw.contentEquals(raw)) throw PatcherException("recompress changed ramdisk contents!")
        log.append("out: ${rebuilt.size} B, ramdisk $outFmt; contents bit-identical to input")
        return log.toString()
    }

    internal fun patchForRoot(
        input: File,
        output: File,
        sovereignInit: ByteArray,
        outFormat: RamdiskFormat,
        maxOutputSize: Int = 8 * 1024 * 1024,
        /** When true (default), the output is padded to [avbPartitionSize] and an
         *  unsigned AVB hash footer is appended so the image is DIRECTLY FLASHABLE.
         *  Pass false to emit the bare boot image (e.g. Cuttlefish, which ignores AVB). */
        avbFooter: Boolean = true,
        avbPartitionSize: Int = 8 * 1024 * 1024,
        avbPartitionName: String = "init_boot"
    ): PatchResult {
        val lines = mutableListOf<String>()
        fun log(m: String) { lines += m }
        if (!input.exists()) throw PatcherException("Input image not found: ${input.path}")
        val image = input.readBytes()
        log("Read ${image.size} bytes from ${input.name}")
        AvbTrailer.detect(image)?.let {
            log("Stock AVB trailer (vbmeta ${it.vbmetaSize} B) — DROPPED (payload-only, orange-state).")
        }
        val header = BootHeader.parse(image)
        log("Header v${header.headerVersion}, page ${header.pageSize}, ramdisk ${header.ramdiskSize}")
        val compressed = header.section(image, Section.RAMDISK)
        val inFormat = RamdiskCodec.detect(compressed)
        val raw = RamdiskCodec.decompress(compressed, inFormat)
        val cpio = CpioArchive.parse(raw)
        val entriesBefore = cpio.entries.size
        log("Stock ramdisk: $inFormat, ${entriesBefore} entries, ${raw.size} B decompressed")

        if (cpio.get("init.real") != null)
            throw PatcherException("ramdisk already has /init.real — refusing to double-patch")
        val renamed = cpio.renameInPlace("init", "init.real")
            ?: throw PatcherException("stock ramdisk has no /init to rename")
        val stockInitBytes = renamed.data
        val stockInitMode = renamed.mode
        cpio.addOrReplace("init", sovereignInit, 0x81ED) // 0100755, appended at end with ino = maxIno + 1
        log("Renamed /init -> /init.real in place (mode 0${stockInitMode.toString(8)}, ${stockInitBytes.size} B); " +
            "appended /init = sovereign_init (${sovereignInit.size} B, 0755)")

        val newCompressed = RamdiskCodec.compress(cpio.toBytes(), outFormat)
        log("Repacked ramdisk as $outFormat: ${newCompressed.size} B (stock compressed was ${compressed.size} B)")
        val rebuilt = header.rebuild(image, newCompressed, header.cmdline)
        if (maxOutputSize > 0 && rebuilt.size > maxOutputSize)
            throw PatcherException("Output ${rebuilt.size} B exceeds partition budget $maxOutputSize B — refusing to write.")
        log("Size guard: raw image ${rebuilt.size} B of $maxOutputSize budget (${maxOutputSize - rebuilt.size} B headroom)")

        // Make the image directly flashable: pad to the partition size and append an
        // unsigned AVB hash footer. A SHORT image (no footer) is why a patcher-made
        // init_boot bootloops on a real Pixel — fastboot writes only the image bytes,
        // leaving the PREVIOUS image's stale AVB footer in the partition tail, which the
        // bootloader then chokes on. The footer is unsigned (algorithm NONE); on an
        // unlocked (orange) device AVB verification is disabled, so it boots. CF ignores
        // AVB entirely, so bare output is fine there (avbFooter = false).
        val finalImage: ByteArray = if (avbFooter) {
            val need = ((rebuilt.size + 4095) / 4096) * 4096 + 4096 // raw(block-aligned) + vbmeta + footer margin
            if (need > avbPartitionSize)
                throw PatcherException("Image + AVB footer needs ~$need B but partition is only $avbPartitionSize B.")
            val img = addHashFooter(rebuilt, avbPartitionName, avbPartitionSize, AVB_SALT)
            log("AVB: padded to $avbPartitionSize B + AVBf hash footer (unsigned, pinned salt, " +
                "partition=$avbPartitionName) — directly flashable.")
            img
        } else {
            log("AVB: bare image (no footer) — caller must pad + footer before flashing a real device.")
            rebuilt
        }

        output.parentFile?.mkdirs()
        output.writeBytes(finalImage)

        val vHeader = BootHeader.parse(rebuilt)
        val vComp = vHeader.section(rebuilt, Section.RAMDISK)
        val vCpio = CpioArchive.parse(RamdiskCodec.decompress(vComp, RamdiskCodec.detect(vComp)))
        val vInit = vCpio.get("init") ?: throw PatcherException("verify: /init missing")
        val vReal = vCpio.get("init.real") ?: throw PatcherException("verify: /init.real missing")
        if (!vInit.data.contentEquals(sovereignInit)) throw PatcherException("verify: /init != sovereign_init")
        if (!vReal.data.contentEquals(stockInitBytes)) throw PatcherException("verify: /init.real != stock init")
        log("Verification passed — /init == sovereign_init, /init.real == stock init (bit-identical), re-parses ${vCpio.entries.size} entries")

        return PatchResult(true, output, header.headerVersion,
            header.headerVersion >= 3 && header.kernelSize == 0,
            outFormat.name, entriesBefore, vCpio.entries.size, lines.joinToString("\n"))
    }

    // ==================================================================
    // AVB hash footer (avbtool add_hash_footer, UNSIGNED) — pure Kotlin.
    //
    // Produces a byte-identical image to:
    //   avbtool add_hash_footer --partition_name <n> --partition_size <N>
    //                           --salt <AVB_SALT>     (no --key => algorithm NONE)
    //
    // Partition layout (N bytes), all AVB integers BIG-endian:
    //   [ raw boot image ]
    //   [ zero pad to 4096 boundary ]           -> vbmeta_offset
    //   [ vbmeta: AvbVBMetaImageHeader(256) + aux block(hash descriptor, 64-padded) ]
    //   [ zero pad ]
    //   [ AvbFooter(64) at the very end ]
    //
    // digest = SHA256(salt || raw-image).  Verified byte-for-byte against the
    // user's avbtool 1.4.0 output (see headless AvbFooterCheck). Unsigned footers
    // boot on an unlocked (orange) device because AVB verification is disabled there.
    // ==================================================================
    private const val AVB_FOOTER_SIZE = 64
    /** Pinned salt — matches the desktop build_init_boot.py (deterministic footer). */
    internal val AVB_SALT: ByteArray = avbHex(
        "50564f5645524549474e2d696e69742d626f6f742d76312d73616c74000000ff")

    private fun avbHex(h: String): ByteArray =
        ByteArray(h.length / 2) { ((h[it * 2].digitToInt(16) shl 4) or h[it * 2 + 1].digitToInt(16)).toByte() }

    private fun avbRoundUp(n: Int, m: Int): Int = ((n + m - 1) / m) * m

    private fun avbU32be(v: Int): ByteArray =
        byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    private fun avbU64be(v: Long): ByteArray =
        ByteArray(8) { ((v ushr (56 - it * 8)) and 0xFF).toByte() }

    private fun avbPutBE32(b: ByteArray, off: Int, v: Int) { avbU32be(v).copyInto(b, off) }
    private fun avbPutBE64(b: ByteArray, off: Int, v: Long) { avbU64be(v).copyInto(b, off) }
    private fun avbFixed(src: ByteArray, size: Int): ByteArray =
        ByteArray(size).also { src.copyInto(it, 0, 0, minOf(src.size, size)) }

    internal fun addHashFooter(
        rawImage: ByteArray,
        partitionName: String,
        partitionSize: Int,
        salt: ByteArray,
        releaseString: String = "avbtool 1.4.0"
    ): ByteArray {
        val blockSize = 4096
        val origSize = rawImage.size

        // digest = SHA256(salt || image)
        val md = MessageDigest.getInstance("SHA-256")
        md.update(salt); md.update(rawImage)
        val digest = md.digest()

        val pn = partitionName.toByteArray(Charsets.US_ASCII)
        // ---- AvbHashDescriptor body (everything after the 16-byte parent) ----
        val body = ByteArrayOutputStream()
        body.write(avbU64be(origSize.toLong()))                              // image_size
        body.write(avbFixed("sha256".toByteArray(Charsets.US_ASCII), 32))    // hash_algorithm[32]
        body.write(avbU32be(pn.size))                                        // partition_name_len
        body.write(avbU32be(salt.size))                                      // salt_len
        body.write(avbU32be(digest.size))                                    // digest_len
        body.write(avbU32be(0))                                              // flags
        body.write(ByteArray(60))                                            // reserved[60]
        body.write(pn); body.write(salt); body.write(digest)
        var bodyB = body.toByteArray()
        val bpad = (8 - bodyB.size % 8) % 8
        if (bpad != 0) bodyB += ByteArray(bpad)                              // 8-byte align
        // ---- descriptor = parent(tag=2 HASH, num_bytes_following) + body ----
        val desc = ByteArrayOutputStream()
        desc.write(avbU64be(2L))                 // AVB_DESCRIPTOR_TAG_HASH = 2
        desc.write(avbU64be(bodyB.size.toLong()))// num_bytes_following
        desc.write(bodyB)
        val descriptor = desc.toByteArray()
        val descriptorsSize = descriptor.size
        // ---- aux block = descriptors, padded to a multiple of 64 ----
        var aux = descriptor
        val apad = avbRoundUp(aux.size, 64) - aux.size
        if (apad != 0) aux += ByteArray(apad)
        // ---- AvbVBMetaImageHeader (256 B) ----
        val h = ByteArray(256)
        "AVB0".toByteArray(Charsets.US_ASCII).copyInto(h, 0)
        avbPutBE32(h, 4, 1)                              // required_libavb_version_major
        avbPutBE32(h, 8, 0)                              // required_libavb_version_minor
        avbPutBE64(h, 12, 0)                             // authentication_data_block_size (unsigned)
        avbPutBE64(h, 20, aux.size.toLong())             // auxiliary_data_block_size
        avbPutBE32(h, 28, 0)                             // algorithm_type = NONE
        avbPutBE64(h, 32, 0); avbPutBE64(h, 40, 0)       // hash offset/size
        avbPutBE64(h, 48, 0); avbPutBE64(h, 56, 0)       // signature offset/size
        avbPutBE64(h, 64, descriptorsSize.toLong()); avbPutBE64(h, 72, 0)  // public_key offset/size
        avbPutBE64(h, 80, descriptorsSize.toLong()); avbPutBE64(h, 88, 0)  // public_key_metadata offset/size
        avbPutBE64(h, 96, 0); avbPutBE64(h, 104, descriptorsSize.toLong()) // descriptors offset/size
        avbPutBE64(h, 112, 0)                            // rollback_index
        avbPutBE32(h, 120, 0); avbPutBE32(h, 124, 0)     // flags, rollback_index_location
        releaseString.toByteArray(Charsets.US_ASCII).copyInto(h, 128)      // release_string[48]
        // reserved[80] @176 stays zero
        val vbmeta = h + aux                             // auth block is empty (size 0)

        // ---- assemble partition ----
        val vbmetaOffset = avbRoundUp(origSize, blockSize)
        if (vbmetaOffset + vbmeta.size + AVB_FOOTER_SIZE > partitionSize)
            throw PatcherException("AVB: image too large for partition ($partitionSize B)")
        val out = ByteArray(partitionSize)
        rawImage.copyInto(out, 0)
        vbmeta.copyInto(out, vbmetaOffset)
        // ---- AvbFooter in the last 64 bytes ----
        val footer = ByteArray(AVB_FOOTER_SIZE)
        "AVBf".toByteArray(Charsets.US_ASCII).copyInto(footer, 0)
        avbPutBE32(footer, 4, 1)                         // version_major
        avbPutBE32(footer, 8, 0)                         // version_minor
        avbPutBE64(footer, 12, origSize.toLong())        // original_image_size
        avbPutBE64(footer, 20, vbmetaOffset.toLong())    // vbmeta_offset
        avbPutBE64(footer, 28, vbmeta.size.toLong())     // vbmeta_size
        footer.copyInto(out, partitionSize - AVB_FOOTER_SIZE)
        return out
    }

    enum class Section { KERNEL, RAMDISK, SECOND, RECOVERY_DTBO, DTB }

    // ==================================================================
    // Boot header
    //
    // v3/v4 header (one 4096 page; header_size is 1580 for v3, 1584 for v4):
    //   magic @0 (8), kernel_size @8, ramdisk_size @12, os_version @16,
    //   header_size @20, reserved @24 (16), header_version @40,
    //   cmdline @44 (1536), signature_size @1580 (v4 only)
    // (Field map corrected 2026-10-21 after the real-image trial: the first
    // version of this parser read cmdline @40 and signature_size @1576 —
    // off by 4 against real images.)
    // v0-v2 header:
    //   magic @0 (8), kernel_size @8, kernel_addr @12, ramdisk_size @16,
    //   ramdisk_addr @20, second_size @24, second_addr @28, tags_addr @32,
    //   page_size @36, header_version @40 (v1+), os_version @44 (v1+),
    //   name @48 (16), cmdline @64 (512), id @576 (32), extra_cmdline @608 (1024),
    //   recovery_dtbo_size @1632 (v1+), recovery_dtbo_offset @1636 (u64, v1+),
    //   header_size @1644 (v1+), dtb_size @1648 (v2), dtb_addr @1652 (u64, v2)
    // ==================================================================

    internal class BootHeader private constructor(
        val headerVersion: Int,
        val pageSize: Int,
        val kernelSize: Int,
        val ramdiskSize: Int,
        val secondSize: Int,
        val recoveryDtboSize: Int,
        val dtbSize: Int,
        val cmdline: String,
        val headerSize: Int
    ) {
        private fun sizes(): Map<Section, Int> = mapOf(
            Section.KERNEL to kernelSize,
            Section.RAMDISK to ramdiskSize,
            Section.SECOND to secondSize,
            Section.RECOVERY_DTBO to recoveryDtboSize,
            Section.DTB to dtbSize
        )

        private fun order(): List<Section> =
            if (headerVersion >= 3) listOf(Section.KERNEL, Section.RAMDISK)
            else listOf(Section.KERNEL, Section.RAMDISK, Section.SECOND, Section.RECOVERY_DTBO, Section.DTB)

        fun section(image: ByteArray, which: Section): ByteArray {
            var off = pageSize
            for (s in order()) {
                val size = sizes()[s] ?: 0
                if (s == which) return image.copyOfRange(off, off + size)
                off += align(size, pageSize)
            }
            return ByteArray(0)
        }

        fun rebuild(image: ByteArray, newRamdisk: ByteArray, newCmdline: String): ByteArray {
            val out = ByteArrayOutputStream()
            if (headerVersion >= 3) {
                val headerBlock = ByteArray(pageSize)
                System.arraycopy(image, 0, headerBlock, 0, minOf(headerSize, pageSize))
                writeU32(headerBlock, 12, newRamdisk.size)
                writeAscii(headerBlock, 44, 1536, newCmdline)
                if (headerVersion >= 4) writeU32(headerBlock, 1580, 0) // signature dropped
                out.write(headerBlock)
                out.write(section(image, Section.KERNEL)); padTo(out, pageSize)
                out.write(newRamdisk); padTo(out, pageSize)
            } else {
                val headerBlock = ByteArray(pageSize)
                System.arraycopy(image, 0, headerBlock, 0, minOf(1660, pageSize))
                writeU32(headerBlock, 16, newRamdisk.size)
                // cmdline split across cmdline (512) + extra_cmdline (1024)
                writeAscii(headerBlock, 64, 512, newCmdline.take(512))
                writeAscii(headerBlock, 608, 1024, newCmdline.drop(512))
                out.write(headerBlock)
                val kernel = section(image, Section.KERNEL)
                val second = section(image, Section.SECOND)
                val dtbo = section(image, Section.RECOVERY_DTBO)
                val dtb = section(image, Section.DTB)
                out.write(kernel); padTo(out, pageSize)
                out.write(newRamdisk); padTo(out, pageSize)
                if (secondSize > 0) { out.write(second); padTo(out, pageSize) }
                if (headerVersion >= 1 && recoveryDtboSize > 0) {
                    // recovery_dtbo_offset is absolute; sections before it are
                    // page-aligned, so patch the offset to the current position.
                    val dtboOffset = out.size().toLong()
                    val bytesSoFar = out.toByteArray()
                    writeU64(bytesSoFar, 1636, dtboOffset)
                    out.reset(); out.write(bytesSoFar)
                    out.write(dtbo); padTo(out, pageSize)
                }
                if (headerVersion >= 2 && dtbSize > 0) { out.write(dtb); padTo(out, pageSize) }
                // Recompute the mkbootimg SHA-1 id over the new section set.
                val body = out.toByteArray()
                val id = computeId(kernel, newRamdisk, second, dtbo, dtb)
                System.arraycopy(id, 0, body, 576, 32)
                return body
            }
            return out.toByteArray()
        }

        private fun computeId(kernel: ByteArray, ramdisk: ByteArray, second: ByteArray,
                              dtbo: ByteArray, dtb: ByteArray): ByteArray {
            val md = MessageDigest.getInstance("SHA-1")
            fun add(data: ByteArray, include: Boolean) {
                if (!include) return
                md.update(data)
                md.update(u32le(data.size))
            }
            add(kernel, true)
            add(ramdisk, true)
            add(second, secondSize > 0 || headerVersion >= 1)
            if (headerVersion >= 1) add(dtbo, true)
            if (headerVersion >= 2) add(dtb, true)
            val digest = md.digest()
            val id = ByteArray(32)
            System.arraycopy(digest, 0, id, 0, digest.size)
            return id
        }

        companion object {
            fun parse(image: ByteArray): BootHeader {
                if (image.size < 2048) throw PatcherException("Image too small to be a boot image")
                if (String(image, 0, 8, Charsets.US_ASCII) != "ANDROID!")
                    throw PatcherException("Bad magic — not an ANDROID! boot image")

                // v3/v4 discriminator: header_size field @20 is 1580 (v3) or 1584 (v4).
                val v34HeaderSize = readU32(image, 20)
                if (v34HeaderSize == 1580 || v34HeaderSize == 1584) {
                    val version = readU32(image, 40)
                    if (version != 3 && version != 4)
                        throw PatcherException("Unsupported header version: $version")
                    val cmdline = readAscii(image, 44, 1536)
                    return BootHeader(
                        headerVersion = version,
                        pageSize = 4096,
                        kernelSize = readU32(image, 8),
                        ramdiskSize = readU32(image, 12),
                        secondSize = 0, recoveryDtboSize = 0, dtbSize = 0,
                        cmdline = cmdline,
                        headerSize = v34HeaderSize
                    )
                }

                val pageSize = readU32(image, 36)
                if (pageSize < 1024 || pageSize > 65536) throw PatcherException("Implausible page size: $pageSize")
                val version = readU32(image, 40)
                if (version > 2) throw PatcherException("Unsupported header version: $version")
                val cmdline = readAscii(image, 64, 512) + readAscii(image, 608, 1024)
                return BootHeader(
                    headerVersion = version,
                    pageSize = pageSize,
                    kernelSize = readU32(image, 8),
                    ramdiskSize = readU32(image, 16),
                    secondSize = readU32(image, 24),
                    recoveryDtboSize = if (version >= 1) readU32(image, 1632) else 0,
                    dtbSize = if (version >= 2) readU32(image, 1648) else 0,
                    cmdline = cmdline.trimEnd(),
                    headerSize = if (version >= 1) readU32(image, 1644) else 0
                )
            }
        }
    }

    // ==================================================================
    // Stock AVB trailer — READ-ONLY detection.
    //
    // A stock init_boot image is laid out as:
    //   [payload][vbmeta blob][zero padding][AVB footer]
    // The footer is a 64-byte struct at the very end of the image, all
    // multi-byte fields BIG-endian (libavb AvbFooter):
    //   magic "AVBf" @+0, version_major @+4, version_minor @+8,
    //   original_image_size @+12 (u64), vbmeta_offset @+20 (u64),
    //   vbmeta_size @+28 (u64), reserved @+36..63.
    //
    // Sovereign never reattaches a stock trailer to a modified image (the
    // blob hashes the old payload). This parser exists so patch() can log
    // exactly what a patch drops — there is deliberately no reattach().
    // (The pre-2026-10-24 AvbFooter modelled a 4096-byte little-endian
    // footer at wrong offsets; it could never match a real image, and it
    // has been removed rather than half-fixed, per the Phase 3 audit.)
    // ==================================================================

    internal class AvbTrailer private constructor(
        val payloadSize: Long,
        val vbmetaOffset: Long,
        val vbmetaSize: Long
    ) {
        companion object {
            private const val FOOTER_SIZE = 64

            fun detect(image: ByteArray): AvbTrailer? {
                if (image.size <= FOOTER_SIZE) return null
                val f = image.size - FOOTER_SIZE
                if (String(image, f, 4, Charsets.US_ASCII) != "AVBf") return null
                val originalSize = readU64BE(image, f + 12)
                val vbmetaOffset = readU64BE(image, f + 20)
                val vbmetaSize = readU64BE(image, f + 28)
                if (originalSize <= 0 || originalSize > f) return null
                if (vbmetaOffset < originalSize || vbmetaOffset + vbmetaSize > f) return null
                return AvbTrailer(originalSize, vbmetaOffset, vbmetaSize)
            }
        }
    }

    // ==================================================================
    // Ramdisk compression codecs
    // ==================================================================

    internal enum class RamdiskFormat { GZIP, LZ4_LEGACY, NONE }

    internal object RamdiskCodec {

        fun detect(data: ByteArray): RamdiskFormat {
            if (data.size >= 2 && data[0] == 0x1F.toByte() && data[1] == 0x8B.toByte()) return RamdiskFormat.GZIP
            if (data.size >= 4 && data[0] == 0x02.toByte() && data[1] == 0x21.toByte() &&
                data[2] == 0x4C.toByte() && data[3] == 0x18.toByte()) return RamdiskFormat.LZ4_LEGACY
            if (data.size >= 6 && data[0] == 0xFD.toByte() && String(data, 1, 5, Charsets.US_ASCII) == "7zXZ")
                throw PatcherException("Ramdisk is xz-compressed — not supported by this patcher yet")
            if (data.size >= 4 && data[0] == 0x28.toByte() && data[1] == 0xB5.toByte() &&
                data[2] == 0x2F.toByte() && data[3] == 0xFD.toByte())
                throw PatcherException("Ramdisk is zstd-compressed — not supported by this patcher yet")
            if (data.size >= 4 && data[0] == 0x04.toByte() && data[1] == 0x22.toByte() &&
                data[2] == 0x4D.toByte() && data[3] == 0x18.toByte())
                throw PatcherException("Ramdisk uses LZ4 frame format (not LZ4 legacy) — not supported yet")
            if (data.size >= 6 && String(data, 0, 6, Charsets.US_ASCII).startsWith("0707")) return RamdiskFormat.NONE
            throw PatcherException("Unrecognized ramdisk format (first bytes: ${data.take(8).joinToString(" ") { "%02X".format(it) }})")
        }

        fun decompress(data: ByteArray, format: RamdiskFormat): ByteArray = when (format) {
            RamdiskFormat.GZIP -> GZIPInputStream(data.inputStream()).readBytes()
            RamdiskFormat.LZ4_LEGACY -> lz4LegacyDecompress(data)
            RamdiskFormat.NONE -> data
        }

        fun compress(data: ByteArray, format: RamdiskFormat): ByteArray = when (format) {
            RamdiskFormat.GZIP -> {
                val out = ByteArrayOutputStream()
                GZIPOutputStream(out).use { it.write(data) }
                out.toByteArray()
            }
            // Real LZ4 block compression in legacy framing. The old
            // lz4LegacyStore wrote raw blocks with the size's high bit set as a
            // private "stored" flag — the Linux kernel's legacy decompressor
            // has no such flag (it reads that as a ~2 GB block and fails), so
            // that output never actually booted; and uncompressed, a payload
            // ramdisk overflows the partition. This emits standard compressed
            // blocks the kernel accepts.
            RamdiskFormat.LZ4_LEGACY -> lz4LegacyCompress(data)
            RamdiskFormat.NONE -> data
        }

        // ---- LZ4 legacy framing: magic u32 0x184C2102, then blocks of
        // ---- (u32 size; high bit set = stored raw), terminated by a 0 u32.

        private fun lz4LegacyStore(data: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(u32le(0x184C2102))
            var off = 0
            val blockMax = 4 * 1024 * 1024
            while (off < data.size) {
                val n = minOf(blockMax, data.size - off)
                out.write(u32le(n or Int.MIN_VALUE))
                out.write(data, off, n)
                off += n
            }
            out.write(u32le(0))
            return out.toByteArray()
        }

        // ---- Real LZ4-HC (level 9) block compressor (legacy framing) ----
        // Legacy frame: magic, then repeated [u32 LE compressed-size][block],
        // each block decompressing to <= 8 MiB. Standard LZ4 block format:
        // token (hi nibble literal len, lo nibble match len - 4), literal-len
        // extension bytes, literals, 2-byte LE offset, match-len extension.
        private const val LZ4_MINMATCH = 4
        private const val LZ4_LASTLITERALS = 5
        private const val LZ4_MFLIMIT = 12          // no match may start in the last 12 bytes
        private const val LZ4_LEGACY_BLOCK = 8 * 1024 * 1024
        private const val LZ4_HC_HASH_LOG = 15
        private const val LZ4_HC_MAX_DISTANCE = 65535
        private const val LZ4_HC_MAX_ATTEMPTS = 256

        private fun lz4LegacyCompress(data: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(u32le(0x184C2102))
            var off = 0
            while (off < data.size) {
                val n = minOf(LZ4_LEGACY_BLOCK, data.size - off)
                val block = lz4CompressBlock(data, off, n)
                out.write(u32le(block.size))
                out.write(block)
                off += n
            }
            return out.toByteArray()
        }

        /** Compress src[start, start+len) as a single standard LZ4 block using LZ4-HC (level 9). */
        private fun lz4CompressBlock(src: ByteArray, start: Int, len: Int): ByteArray {
            val out = ByteArrayOutputStream()
            if (len == 0) return out.toByteArray()

            val hashTable = IntArray(1 shl LZ4_HC_HASH_LOG) { -1 }
            val chainTable = CharArray(65536) // unsigned 16-bit delta 1..65535, 0 = end of chain
            var nextToUpdate = start

            fun read4(p: Int): Int =
                (src[p].toInt() and 0xFF) or
                ((src[p + 1].toInt() and 0xFF) shl 8) or
                ((src[p + 2].toInt() and 0xFF) shl 16) or
                ((src[p + 3].toInt() and 0xFF) shl 24)

            fun hash4(v: Int): Int = (v * -1640531527) ushr (32 - LZ4_HC_HASH_LOG)

            fun writeExt(o: ByteArrayOutputStream, extra: Int) {
                var r = extra
                while (r >= 255) { o.write(255); r -= 255 }
                o.write(r)
            }

            fun insert(target: Int) {
                while (nextToUpdate < target) {
                    val h = hash4(read4(nextToUpdate))
                    val prev = hashTable[h]
                    val delta = if (prev < start || nextToUpdate - prev > LZ4_HC_MAX_DISTANCE) 0 else nextToUpdate - prev
                    chainTable[nextToUpdate and 0xFFFF] = delta.toChar()
                    hashTable[h] = nextToUpdate
                    nextToUpdate++
                }
            }

            val end = start + len
            val mflimit = end - LZ4_MFLIMIT
            val matchlimit = end - LZ4_LASTLITERALS

            fun findBestMatch(pos: Int, minLenToBeat: Int): Long {
                insert(pos)
                if (minLenToBeat > 0 && pos + minLenToBeat >= matchlimit) return 0L
                val lowLimit = maxOf(start, pos - LZ4_HC_MAX_DISTANCE)
                val target4 = read4(pos)
                var ref = hashTable[hash4(target4)]
                var bestLen = minLenToBeat
                var bestRef = -1
                var attempts = LZ4_HC_MAX_ATTEMPTS
                while (ref >= lowLimit && attempts-- > 0) {
                    if (bestLen == 0 || (pos + bestLen < matchlimit && src[ref + bestLen] == src[pos + bestLen])) {
                        if (read4(ref) == target4) {
                            var ml = LZ4_MINMATCH
                            while (pos + ml < matchlimit && src[ref + ml] == src[pos + ml]) ml++
                            if (ml > bestLen) {
                                bestLen = ml
                                bestRef = ref
                                if (pos + bestLen >= matchlimit) break
                            }
                        }
                    }
                    val delta = chainTable[ref and 0xFFFF].code
                    if (delta == 0) break
                    ref -= delta
                }
                return if (bestRef < 0) 0L else (bestLen.toLong() shl 32) or (bestRef.toLong() and 0xFFFFFFFFL)
            }

            var anchor = start
            var ip = start
            if (len >= LZ4_MFLIMIT + 1) {
                while (ip < mflimit) {
                    val found = findBestMatch(ip, 0)
                    var ml = (found ushr 32).toInt()
                    if (ml < LZ4_MINMATCH) {
                        ip++
                        continue
                    }
                    var ref = found.toInt()
                    // 2-step lazy lookahead
                    while (true) {
                        if (ip + 1 < mflimit) {
                            val next1 = findBestMatch(ip + 1, ml)
                            val ml1 = (next1 ushr 32).toInt()
                            if (ml1 > ml) {
                                ip += 1
                                ml = ml1
                                ref = next1.toInt()
                                continue
                            }
                        }
                        if (ip + 2 < mflimit) {
                            val next2 = findBestMatch(ip + 2, ml + 1)
                            val ml2 = (next2 ushr 32).toInt()
                            if (ml2 > ml + 1) {
                                ip += 2
                                ml = ml2
                                ref = next2.toInt()
                                continue
                            }
                        }
                        break
                    }
                    val litLen = ip - anchor
                    val matchCode = ml - LZ4_MINMATCH
                    val token = ((if (litLen >= 15) 15 else litLen) shl 4) or
                            (if (matchCode >= 15) 15 else matchCode)
                    out.write(token)
                    if (litLen >= 15) writeExt(out, litLen - 15)
                    out.write(src, anchor, litLen)
                    val offset = ip - ref
                    out.write(offset and 0xFF); out.write((offset ushr 8) and 0xFF)
                    if (matchCode >= 15) writeExt(out, matchCode - 15)
                    ip += ml
                    anchor = ip
                }
            }
            // trailing literals (always a literals-only sequence, no match)
            val litLen = end - anchor
            out.write((if (litLen >= 15) 15 else litLen) shl 4)
            if (litLen >= 15) writeExt(out, litLen - 15)
            out.write(src, anchor, litLen)
            return out.toByteArray()
        }

        private fun lz4LegacyDecompress(data: ByteArray): ByteArray {
            var pos = 0
            if (readU32(data, pos) != 0x184C2102) throw PatcherException("Bad LZ4 legacy magic")
            pos += 4
            val out = ByteArrayOutputStream()
            while (pos + 4 <= data.size) {
                val token = readU32(data, pos); pos += 4
                if (token == 0) break
                val stored = token < 0
                val len = if (stored) token and Int.MAX_VALUE else token
                if (pos + len > data.size) throw PatcherException("LZ4 block overruns input")
                if (stored) {
                    out.write(data, pos, len)
                } else {
                    out.write(lz4BlockDecode(data, pos, len))
                }
                pos += len
            }
            return out.toByteArray()
        }

        /** Standard LZ4 block-format decoder (token / literals / offset / match). */
        private fun lz4BlockDecode(src: ByteArray, start: Int, len: Int): ByteArray {
            val end = start + len
            var pos = start
            val out = mutableListOf<Byte>()
            fun extLen(first: Int): Int {
                var n = first
                if (n == 15) {
                    while (true) {
                        val b = src[pos++].toInt() and 0xFF
                        n += b
                        if (b != 255) break
                    }
                }
                return n
            }
            while (pos < end) {
                val token = src[pos++].toInt() and 0xFF
                val litLen = extLen(token shr 4)
                repeat(litLen) { out.add(src[pos++]) }
                if (pos >= end) break
                val offset = (src[pos].toInt() and 0xFF) or ((src[pos + 1].toInt() and 0xFF) shl 8)
                pos += 2
                if (offset == 0) throw PatcherException("LZ4 decode: zero offset")
                val matchLen = extLen(token and 0x0F) + 4
                var m = out.size - offset
                if (m < 0) throw PatcherException("LZ4 decode: offset before start")
                repeat(matchLen) { out.add(out[m++]) }
            }
            val result = ByteArray(out.size)
            for (i in out.indices) result[i] = out[i]
            return result
        }
    }

    // ==================================================================
    // CPIO (newc) archive
    //   110-byte ASCII header: magic "070701" + 13 fields of 8 hex chars:
    //   ino, mode, uid, gid, nlink, mtime, filesize, devMajor, devMinor,
    //   rdevMajor, rdevMinor, namesize (incl. NUL), check.
    //   Name and data are each padded to a 4-byte boundary. The archive
    //   ends with a "TRAILER!!!" entry and is padded to 512 bytes.
    // ==================================================================

    internal class CpioArchive private constructor(
        val entries: MutableList<Entry>,
        private val trailer: Entry? = null
    ) {
        data class Entry(
            var name: String,
            var mode: Int,
            var uid: Int,
            var gid: Int,
            var mtime: Long,
            var data: ByteArray,
            var ino: Int = 0,
            var nlink: Int = 1,
            var devMajor: Int = 0,
            var devMinor: Int = 0,
            var rdevMajor: Int = 0,
            var rdevMinor: Int = 0,
            var check: Int = 0
        )

        fun get(name: String): Entry? = entries.firstOrNull { it.name == name }

        fun remove(name: String): Boolean = entries.removeAll { it.name == name }

        fun maxIno(): Int = entries.maxOfOrNull { it.ino } ?: 0

        fun renameInPlace(oldName: String, newName: String): Entry? {
            val entry = get(oldName) ?: return null
            entry.name = newName
            return entry
        }

        fun addOrReplace(name: String, data: ByteArray, mode: Int) {
            val existing = get(name)
            if (existing != null) {
                existing.data = data
                existing.mode = mode
            } else {
                entries.add(
                    Entry(
                        name = name,
                        mode = mode,
                        uid = 0,
                        gid = 0,
                        mtime = 0,
                        data = data,
                        ino = maxIno() + 1,
                        nlink = 1,
                        devMajor = 0,
                        devMinor = 0,
                        rdevMajor = 0,
                        rdevMinor = 0,
                        check = 0
                    )
                )
            }
        }

        fun toBytes(): ByteArray {
            val out = ByteArrayOutputStream()
            fun writeEntry(e: Entry) {
                val nameBytes = e.name.toByteArray(Charsets.US_ASCII)
                val fields = intArrayOf(
                    e.ino, e.mode, e.uid, e.gid, e.nlink, e.mtime.toInt(), e.data.size,
                    e.devMajor, e.devMinor, e.rdevMajor, e.rdevMinor, nameBytes.size + 1, e.check
                )
                val header = StringBuilder("070701")
                for (f in fields) header.append("%08X".format(f))
                out.write(header.toString().toByteArray(Charsets.US_ASCII))
                out.write(nameBytes); out.write(0)
                pad4(out)
                out.write(e.data)
                pad4(out)
            }
            for (e in entries) writeEntry(e)
            writeEntry(
                trailer ?: Entry(
                    name = "TRAILER!!!",
                    mode = 0, uid = 0, gid = 0, mtime = 0,
                    data = ByteArray(0), ino = 0, nlink = 1
                )
            )
            while (out.size() % 512 != 0) out.write(0)
            return out.toByteArray()
        }

        private fun pad4(out: ByteArrayOutputStream) {
            while (out.size() % 4 != 0) out.write(0)
        }

        companion object {
            fun parse(data: ByteArray): CpioArchive {
                val entries = mutableListOf<Entry>()
                var parsedTrailer: Entry? = null
                var pos = 0
                fun hex(at: Int): Int {
                    val s = String(data, at, 8, Charsets.US_ASCII)
                    return s.toLongOrNull(16)?.toInt()
                        ?: throw PatcherException("Bad CPIO hex field at $at: $s")
                }
                while (pos + 110 <= data.size) {
                    val magic = String(data, pos, 6, Charsets.US_ASCII)
                    if (magic != "070701" && magic != "070702")
                        throw PatcherException("Bad CPIO magic at $pos: $magic")
                    val ino = hex(pos + 6)
                    val mode = hex(pos + 14)
                    val uid = hex(pos + 22)
                    val gid = hex(pos + 30)
                    val nlink = hex(pos + 38)
                    val mtime = hex(pos + 46).toLong() and 0xFFFFFFFFL
                    val fileSize = hex(pos + 54)
                    val devMajor = hex(pos + 62)
                    val devMinor = hex(pos + 70)
                    val rdevMajor = hex(pos + 78)
                    val rdevMinor = hex(pos + 86)
                    val nameSize = hex(pos + 94)
                    val check = hex(pos + 102)
                    val nameStart = pos + 110
                    if (nameStart + nameSize > data.size) throw PatcherException("CPIO name overruns archive")
                    val name = String(data, nameStart, nameSize, Charsets.US_ASCII).trimEnd('\u0000')
                    val dataStart = align(nameStart + nameSize, 4)
                    if (dataStart + fileSize > data.size) throw PatcherException("CPIO data overruns archive for $name")
                    if (name == "TRAILER!!!") {
                        parsedTrailer = Entry(
                            name = name,
                            mode = mode,
                            uid = uid,
                            gid = gid,
                            mtime = mtime,
                            data = ByteArray(0),
                            ino = ino,
                            nlink = nlink,
                            devMajor = devMajor,
                            devMinor = devMinor,
                            rdevMajor = rdevMajor,
                            rdevMinor = rdevMinor,
                            check = check
                        )
                        break
                    }
                    val bytes = data.copyOfRange(dataStart, dataStart + fileSize)
                    entries.add(
                        Entry(
                            name = name,
                            mode = mode,
                            uid = uid,
                            gid = gid,
                            mtime = mtime,
                            data = bytes,
                            ino = ino,
                            nlink = nlink,
                            devMajor = devMajor,
                            devMinor = devMinor,
                            rdevMajor = rdevMajor,
                            rdevMinor = rdevMinor,
                            check = check
                        )
                    )
                    pos = align(dataStart + fileSize, 4)
                }
                return CpioArchive(entries, parsedTrailer)
            }
        }
    }

    // ==================================================================
    // Little-endian / ASCII helpers
    // ==================================================================

    internal fun readU32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
                ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)

    internal fun readU64(b: ByteArray, off: Int): Long =
        readU32(b, off).toLong() and 0xFFFFFFFFL or (readU32(b, off + 4).toLong() shl 32)

    /** Big-endian u64 — the AVB footer's field order. Used by AvbTrailer only. */
    internal fun readU64BE(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }

    internal fun writeU32(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v shr 8) and 0xFF).toByte()
        b[off + 2] = ((v shr 16) and 0xFF).toByte()
        b[off + 3] = ((v shr 24) and 0xFF).toByte()
    }

    internal fun writeU64(b: ByteArray, off: Int, v: Long) {
        writeU32(b, off, (v and 0xFFFFFFFFL).toInt())
        writeU32(b, off + 4, (v shr 32).toInt())
    }

    internal fun u32le(v: Int): ByteArray {
        val b = ByteArray(4)
        writeU32(b, 0, v)
        return b
    }

    internal fun readAscii(b: ByteArray, off: Int, len: Int): String {
        var end = off
        val limit = minOf(off + len, b.size)
        while (end < limit && b[end] != 0.toByte()) end++
        return String(b, off, end - off, Charsets.US_ASCII)
    }

    internal fun writeAscii(b: ByteArray, off: Int, len: Int, s: String) {
        for (i in 0 until len) b[off + i] = 0
        val bytes = s.toByteArray(Charsets.US_ASCII)
        val n = minOf(bytes.size, len - 1)
        System.arraycopy(bytes, 0, b, off, n)
    }

    internal fun align(size: Int, page: Int): Int =
        if (size == 0) 0 else ((size + page - 1) / page) * page

    internal fun padTo(out: ByteArrayOutputStream, page: Int) {
        while (out.size() % page != 0) out.write(0)
    }
}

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
 *   4. Recompresses, rebuilds the image with an updated header (v0-v2 get a fresh
 *      SHA-1 id per the mkbootimg spec; a v4 boot signature, if present, is dropped
 *      and logged — rooted/unlocked devices do not require it), and preserves an
 *      AVB footer if the image carries one (original_image_size updated; the vbmeta
 *      blob is carried across unchanged, so vbmeta verification must be disabled on
 *      the device — the standard state for rooted phones. Hashes are NOT recomputed.)
 *   5. Verifies the output by re-parsing it before reporting success.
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
        val stripVerityTokens: Boolean = false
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

        val avb = AvbFooter.detach(original)
        val image = avb?.payload ?: original
        if (avb != null) log("AVB footer detected (vbmeta ${avb.vbmetaSize} bytes) — will be preserved")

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

        var rebuilt = header.rebuild(image, newCompressed, cmdline)
        if (header.headerVersion >= 4) log("Note: v4 boot signature section dropped (not required on unlocked devices)")
        if (avb != null) {
            rebuilt = avb.reattach(rebuilt)
            log("AVB footer re-attached with updated original_image_size")
        }

        output.parentFile?.mkdirs()
        output.writeBytes(rebuilt)
        log("Wrote ${rebuilt.size} bytes to ${output.path}")

        // Verify by full re-parse of what we just wrote.
        val checkAvb = AvbFooter.detach(rebuilt)
        val checkHeader = BootHeader.parse(checkAvb?.payload ?: rebuilt)
        val checkRamdisk = checkHeader.section(checkAvb?.payload ?: rebuilt, Section.RAMDISK)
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
        val avb = AvbFooter.detach(bytes)
        val image = avb?.payload ?: bytes
        val header = BootHeader.parse(image)
        val ramdisk = header.section(image, Section.RAMDISK)
        val format = RamdiskCodec.detect(ramdisk)
        val cpio = CpioArchive.parse(RamdiskCodec.decompress(ramdisk, format))
        val base = "OK — header v${header.headerVersion}, ramdisk $format, ${cpio.entries.size} entries"
        return if (avb != null) "$base, AVB footer present" else base
    }

    enum class Section { KERNEL, RAMDISK, SECOND, RECOVERY_DTBO, DTB }

    // ==================================================================
    // Boot header
    //
    // v3/v4 header (1584 bytes, one 4096 page):
    //   magic @0 (8), kernel_size @8, ramdisk_size @12, os_version @16,
    //   header_size @20 (=1584), reserved @24 (16), cmdline @40 (1536),
    //   signature_size @1576 (v4 only)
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
        val cmdline: String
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
                System.arraycopy(image, 0, headerBlock, 0, minOf(1584, pageSize))
                writeU32(headerBlock, 12, newRamdisk.size)
                writeAscii(headerBlock, 40, 1536, newCmdline)
                if (headerVersion >= 4) writeU32(headerBlock, 1576, 0) // signature dropped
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

                // v3/v4 discriminator: header_size field @20 == 1584.
                if (readU32(image, 20) == 1584) {
                    val v4 = readU32(image, 1576) != 0 || isV4BySize(image)
                    val cmdline = readAscii(image, 40, 1536)
                    return BootHeader(
                        headerVersion = if (v4) 4 else 3,
                        pageSize = 4096,
                        kernelSize = readU32(image, 8),
                        ramdiskSize = readU32(image, 12),
                        secondSize = 0, recoveryDtboSize = 0, dtbSize = 0,
                        cmdline = cmdline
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
                    cmdline = cmdline.trimEnd()
                )
            }

            /** v4 detection helper: signature_size @1576 can legitimately be 0 in a
             *  v4 image whose signature was stripped; in that case we cannot tell v3
             *  from v4 — and don't need to: ramdisk layout is identical, and rebuild
             *  treats both the same apart from zeroing that field. Returns false. */
            private fun isV4BySize(image: ByteArray): Boolean = false
        }
    }

    // ==================================================================
    // AVB footer (4096 bytes at end of image)
    //   magic "AVBf" @0, version_major @4, version_minor @8,
    //   original_image_size @16 (u64), vbmeta_offset @24 (u64), vbmeta_size @32 (u64)
    // ==================================================================

    internal class AvbFooter private constructor(
        val payload: ByteArray,
        val vbmetaBlob: ByteArray,
        val vbmetaSize: Long
    ) {
        fun reattach(newPayload: ByteArray): ByteArray {
            val out = ByteArray(newPayload.size + vbmetaBlob.size + FOOTER_SIZE)
            System.arraycopy(newPayload, 0, out, 0, newPayload.size)
            System.arraycopy(vbmetaBlob, 0, out, newPayload.size, vbmetaBlob.size)
            val f = newPayload.size + vbmetaBlob.size
            System.arraycopy("AVBf".toByteArray(Charsets.US_ASCII), 0, out, f, 4)
            writeU32(out, f + 4, 1)
            writeU32(out, f + 8, 0)
            writeU64(out, f + 16, newPayload.size.toLong())
            writeU64(out, f + 24, newPayload.size.toLong())
            writeU64(out, f + 32, vbmetaBlob.size.toLong())
            return out
        }

        companion object {
            private const val FOOTER_SIZE = 4096

            fun detach(image: ByteArray): AvbFooter? {
                if (image.size <= FOOTER_SIZE) return null
                val f = image.size - FOOTER_SIZE
                if (String(image, f, 4, Charsets.US_ASCII) != "AVBf") return null
                val originalSize = readU64(image, f + 16)
                val vbmetaOffset = readU64(image, f + 24)
                val vbmetaSize = readU64(image, f + 32)
                if (originalSize <= 0 || originalSize > image.size) return null
                if (vbmetaOffset < originalSize || vbmetaOffset + vbmetaSize > f) return null
                return AvbFooter(
                    payload = image.copyOfRange(0, originalSize.toInt()),
                    vbmetaBlob = image.copyOfRange(vbmetaOffset.toInt(), (vbmetaOffset + vbmetaSize).toInt()),
                    vbmetaSize = vbmetaSize
                )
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
            // Stored (uncompressed) blocks inside LZ4-legacy framing: perfectly
            // valid per the format spec — every LZ4 decoder accepts them. Slightly
            // larger output, zero risk of a buggy hand-rolled compressor.
            RamdiskFormat.LZ4_LEGACY -> lz4LegacyStore(data)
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
        val entries: MutableList<Entry>
    ) {
        data class Entry(
            val name: String,
            var mode: Int,
            var uid: Int,
            var gid: Int,
            var mtime: Long,
            var data: ByteArray
        )

        fun get(name: String): Entry? = entries.firstOrNull { it.name == name }

        fun remove(name: String): Boolean = entries.removeAll { it.name == name }

        fun addOrReplace(name: String, data: ByteArray, mode: Int) {
            val existing = get(name)
            if (existing != null) {
                existing.data = data
                existing.mode = mode
            } else {
                entries.add(Entry(name, mode, 0, 0, 0, data))
            }
        }

        fun toBytes(): ByteArray {
            val out = ByteArrayOutputStream()
            var ino = 1
            fun writeEntry(e: Entry) {
                val nameBytes = e.name.toByteArray(Charsets.US_ASCII)
                val fields = intArrayOf(
                    ino++, e.mode, e.uid, e.gid, 1, e.mtime.toInt(), e.data.size,
                    0, 0, 0, 0, nameBytes.size + 1, 0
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
            // Trailer
            val trailer = Entry("TRAILER!!!", 0, 0, 0, 0, ByteArray(0))
            val nameBytes = trailer.name.toByteArray(Charsets.US_ASCII)
            val header = StringBuilder("070701")
            val fields = intArrayOf(0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, nameBytes.size + 1, 0)
            for (f in fields) header.append("%08X".format(f))
            out.write(header.toString().toByteArray(Charsets.US_ASCII))
            out.write(nameBytes); out.write(0)
            pad4(out)
            while (out.size() % 512 != 0) out.write(0)
            return out.toByteArray()
        }

        private fun pad4(out: ByteArrayOutputStream) {
            while (out.size() % 4 != 0) out.write(0)
        }

        companion object {
            fun parse(data: ByteArray): CpioArchive {
                val entries = mutableListOf<Entry>()
                var pos = 0
                fun hex(at: Int): Int {
                    val s = String(data, at, 8, Charsets.US_ASCII)
                    return s.toIntOrNull(16) ?: throw PatcherException("Bad CPIO hex field at $at: $s")
                }
                while (pos + 110 <= data.size) {
                    val magic = String(data, pos, 6, Charsets.US_ASCII)
                    if (magic != "070701" && magic != "070702")
                        throw PatcherException("Bad CPIO magic at $pos: $magic")
                    val mode = hex(pos + 14)
                    val uid = hex(pos + 22)
                    val gid = hex(pos + 30)
                    val mtime = hex(pos + 46).toLong()
                    val fileSize = hex(pos + 54)
                    val nameSize = hex(pos + 94)
                    val nameStart = pos + 110
                    if (nameStart + nameSize > data.size) throw PatcherException("CPIO name overruns archive")
                    val name = String(data, nameStart, nameSize, Charsets.US_ASCII).trimEnd('\u0000')
                    val dataStart = align(nameStart + nameSize, 4)
                    if (dataStart + fileSize > data.size) throw PatcherException("CPIO data overruns archive for $name")
                    if (name == "TRAILER!!!") break
                    val bytes = data.copyOfRange(dataStart, dataStart + fileSize)
                    entries.add(Entry(name, mode, uid, gid, mtime, bytes))
                    pos = align(dataStart + fileSize, 4)
                }
                return CpioArchive(entries)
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

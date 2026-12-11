package com.sovereign.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Random

class BootImagePatcherTest {

    private fun buildNewcEntry(
        ino: Int,
        mode: Int,
        uid: Int,
        gid: Int,
        nlink: Int,
        mtime: Int,
        devMajor: Int,
        devMinor: Int,
        rdevMajor: Int,
        rdevMinor: Int,
        name: String,
        data: ByteArray,
        check: Int = 0
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val nameBytes = name.toByteArray(Charsets.US_ASCII)
        val fields = intArrayOf(
            ino, mode, uid, gid, nlink, mtime, data.size,
            devMajor, devMinor, rdevMajor, rdevMinor, nameBytes.size + 1, check
        )
        val hdr = StringBuilder("070701")
        for (f in fields) hdr.append("%08X".format(f))
        out.write(hdr.toString().toByteArray(Charsets.US_ASCII))
        out.write(nameBytes)
        out.write(0)
        while (out.size() % 4 != 0) out.write(0)
        out.write(data)
        while (out.size() % 4 != 0) out.write(0)
        return out.toByteArray()
    }

    private fun buildSampleCpio(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(buildNewcEntry(300000, 0x41ED, 0, 0, 1, 0, 0, 0, 0, 0, "dev", ByteArray(0)))
        out.write(buildNewcEntry(300001, 0x21ED, 0, 0, 1, 0, 0, 0, 1, 3, "dev/null", ByteArray(0)))
        out.write(buildNewcEntry(300002, 0x21ED, 0, 0, 1, 0, 0, 0, 5, 1, "dev/console", ByteArray(0)))
        out.write(buildNewcEntry(300003, 0x21ED, 0, 0, 1, 0, 0, 0, 1, 9, "dev/urandom", ByteArray(0)))
        out.write(buildNewcEntry(300004, 0x21ED, 0, 0, 1, 0, 0, 0, 1, 11, "dev/kmsg", ByteArray(0)))
        out.write(buildNewcEntry(300015, 0x81E8, 0, 0, 1, 0, 0, 0, 0, 0, "init", "stock-init-bytes".toByteArray()))
        out.write(buildNewcEntry(300016, 0x41ED, 0, 0, 2, 123, 3, 4, 0, 0, "system", ByteArray(0), check = 0x1234))
        out.write(buildNewcEntry(300016, 0x01ED, 0, 0, 1, 0, 0, 0, 0, 0, "TRAILER!!!", ByteArray(0)))
        while (out.size() % 512 != 0) out.write(0)
        return out.toByteArray()
    }

    private fun buildMinimalV4BootImage(ramdisk: ByteArray): ByteArray {
        val pageSize = 4096
        val header = ByteArray(pageSize)
        "ANDROID!".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        BootImagePatcher.writeU32(header, 8, 0) // kernel_size
        BootImagePatcher.writeU32(header, 12, ramdisk.size)
        BootImagePatcher.writeU32(header, 16, 0x220001AC) // os_version
        BootImagePatcher.writeU32(header, 20, 1584) // header_size (v4)
        BootImagePatcher.writeU32(header, 40, 4) // header_version
        val paddedRamdiskSize = ((ramdisk.size + pageSize - 1) / pageSize) * pageSize
        val out = ByteArray(pageSize + paddedRamdiskSize)
        header.copyInto(out, 0)
        ramdisk.copyInto(out, pageSize)
        return out
    }

    @Test
    fun cpioRoundTripPreservesAllHeaderFieldsAndTrailer() {
        val original = buildSampleCpio()
        val parsed = BootImagePatcher.CpioArchive.parse(original)
        val reserialized = parsed.toBytes()
        assertArrayEquals(original, reserialized)

        val devNull = parsed.get("dev/null")
        assertNotNull(devNull)
        assertEquals(1, devNull!!.rdevMajor)
        assertEquals(3, devNull.rdevMinor)
        assertEquals(300001, devNull.ino)

        val devKmsg = parsed.get("dev/kmsg")
        assertNotNull(devKmsg)
        assertEquals(1, devKmsg!!.rdevMajor)
        assertEquals(11, devKmsg.rdevMinor)
    }

    @Test
    fun patchForRootRenamesInitInPlaceAndAppendsNewInitAtEnd() {
        val stockCpio = buildSampleCpio()
        val stockRamdisk = BootImagePatcher.RamdiskCodec.compress(
            stockCpio, BootImagePatcher.RamdiskFormat.LZ4_LEGACY
        )
        val stockImgBytes = buildMinimalV4BootImage(stockRamdisk)
        val newInitBytes = ByteArray(4096) { (it * 7).toByte() }

        val tmpDir = Files.createTempDirectory("boot-patcher-test").toFile()
        try {
            val inFile = File(tmpDir, "stock.img").apply { writeBytes(stockImgBytes) }
            val outFile = File(tmpDir, "patched.img")
            val result = BootImagePatcher.patchForRoot(
                input = inFile,
                output = outFile,
                sovereignInit = newInitBytes,
                outFormat = BootImagePatcher.RamdiskFormat.LZ4_LEGACY,
                avbFooter = false
            )
            assertTrue(result.success)

            val outBytes = outFile.readBytes()
            val hdr = BootImagePatcher.BootHeader.parse(outBytes)
            val rd = hdr.section(outBytes, BootImagePatcher.Section.RAMDISK)
            val decompressed = BootImagePatcher.RamdiskCodec.decompress(
                rd, BootImagePatcher.RamdiskFormat.LZ4_LEGACY
            )
            val outCpio = BootImagePatcher.CpioArchive.parse(decompressed)

            // Entry order: init.real stayed at index 5; new init appended at index 7 (end)
            val names = outCpio.entries.map { it.name }
            assertEquals(
                listOf("dev", "dev/null", "dev/console", "dev/urandom", "dev/kmsg", "init.real", "system", "init"),
                names
            )

            val initReal = outCpio.entries[5]
            assertEquals(300015, initReal.ino)
            assertEquals(0x81E8, initReal.mode)
            assertArrayEquals("stock-init-bytes".toByteArray(), initReal.data)

            val newInit = outCpio.entries[7]
            assertEquals(300017, newInit.ino)
            assertEquals(0x81ED, newInit.mode)
            assertEquals(1, newInit.nlink)
            assertEquals(0, newInit.uid)
            assertEquals(0, newInit.gid)
            assertEquals(0L, newInit.mtime)
            assertArrayEquals(newInitBytes, newInit.data)

            // Device nodes kept their rdev intact
            assertEquals(5, outCpio.get("dev/console")!!.rdevMajor)
            assertEquals(1, outCpio.get("dev/console")!!.rdevMinor)
            assertEquals(1, outCpio.get("dev/urandom")!!.rdevMajor)
            assertEquals(9, outCpio.get("dev/urandom")!!.rdevMinor)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun lz4HcLegacyRoundTripHandlesEdgeAndLargeInputs() {
        val rng = Random(42)
        val cases = listOf(
            ByteArray(0),
            byteArrayOf(0x41),
            byteArrayOf(1, 2, 3, 4, 5),
            ByteArray(12) { it.toByte() },
            ByteArray(13) { it.toByte() },
            ByteArray(64 * 1024).also { rng.nextBytes(it) },
            ByteArray(256 * 1024) { (it % 37).toByte() },
            buildMixedPayload(2 * 1024 * 1024, rng)
        )
        for ((idx, input) in cases.withIndex()) {
            val compressed = BootImagePatcher.RamdiskCodec.compress(
                input, BootImagePatcher.RamdiskFormat.LZ4_LEGACY
            )
            val decompressed = BootImagePatcher.RamdiskCodec.decompress(
                compressed, BootImagePatcher.RamdiskFormat.LZ4_LEGACY
            )
            assertArrayEquals("Mismatch on case $idx (len=${input.size})", input, decompressed)
        }

        // Verify strong compression on structured repetitive payload
        val structured = ByteArray(1024 * 1024) { ((it / 16) % 251).toByte() }
        val compStructured = BootImagePatcher.RamdiskCodec.compress(
            structured, BootImagePatcher.RamdiskFormat.LZ4_LEGACY
        )
        assertTrue(
            "Expected strong LZ4-HC compression, got ${compStructured.size} B",
            compStructured.size < structured.size / 10
        )
    }

    private fun buildMixedPayload(size: Int, rng: Random): ByteArray {
        val out = ByteArray(size)
        var i = 0
        while (i < size) {
            val run = minOf(4096, size - i)
            if ((i / 4096) % 3 == 0) {
                val pat = "070701000493E0000081A400000000".toByteArray()
                for (j in 0 until run) out[i + j] = pat[j % pat.size]
            } else {
                val tmp = ByteArray(run)
                rng.nextBytes(tmp)
                tmp.copyInto(out, i)
            }
            i += run
        }
        return out
    }
}

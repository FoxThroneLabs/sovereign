package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class RootProviderScannerTest {

    // ---- builders (uncompressed CPIO + minimal v4 boot image) ----

    private fun newc(ino: Int, mode: Int, name: String, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val nameBytes = name.toByteArray(Charsets.US_ASCII)
        val fields = intArrayOf(ino, mode, 0, 0, 1, 0, data.size, 0, 0, 0, 0, nameBytes.size + 1, 0)
        val hdr = StringBuilder("070701")
        for (f in fields) hdr.append("%08X".format(f))
        out.write(hdr.toString().toByteArray(Charsets.US_ASCII))
        out.write(nameBytes); out.write(0)
        while (out.size() % 4 != 0) out.write(0)
        out.write(data)
        while (out.size() % 4 != 0) out.write(0)
        return out.toByteArray()
    }

    private fun cpio(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        var ino = 300000
        for ((name, data) in entries) {
            val mode = if (name == "init" || name.contains("init")) 0x81ED else 0x41ED
            out.write(newc(ino++, mode, name, data))
        }
        out.write(newc(ino, 0x01ED, "TRAILER!!!", ByteArray(0)))
        while (out.size() % 512 != 0) out.write(0)
        return out.toByteArray()
    }

    /** v4 image with optional kernel + ramdisk sections (pageSize 4096). */
    private fun bootImage(kernel: ByteArray, ramdisk: ByteArray): ByteArray {
        val page = 4096
        fun pad(n: Int) = ((n + page - 1) / page) * page
        val header = ByteArray(page)
        "ANDROID!".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        BootImagePatcher.writeU32(header, 8, kernel.size)    // kernel_size
        BootImagePatcher.writeU32(header, 12, ramdisk.size)  // ramdisk_size
        BootImagePatcher.writeU32(header, 20, 1584)          // header_size (v4)
        BootImagePatcher.writeU32(header, 40, 4)             // header_version
        val kPad = pad(kernel.size); val rPad = pad(ramdisk.size)
        val out = ByteArray(page + kPad + rPad)
        header.copyInto(out, 0)
        kernel.copyInto(out, page)
        ramdisk.copyInto(out, page + kPad)
        return out
    }

    private fun filler(size: Int, marker: String = "", at: Int = 0): ByteArray {
        val b = ByteArray(size) { 'A'.code.toByte() }
        if (marker.isNotEmpty()) marker.toByteArray(Charsets.US_ASCII).copyInto(b, at)
        return b
    }

    // ---- tests ----

    @Test fun detectsSovereign() {
        val rd = cpio(listOf(
            "init" to "sovereign /init --socket @sovereignd /dev/sovereign/token".toByteArray(),
            "init.real" to "stock-init".toByteArray()
        ))
        val r = RootProviderScanner.scan(bootImage(ByteArray(0), rd), null)
        assertTrue(r.sovereignPresent)
        assertFalse(r.conflict)
        val d = r.detections.first { it.provider == RootProviderScanner.Provider.SOVEREIGN }
        assertEquals(RootProviderScanner.Confidence.DEFINITE, d.confidence)
    }

    @Test fun detectsMagiskInInitBoot() {
        val rd = cpio(listOf(
            "init" to "magiskinit\u0000...MAGISK...".toByteArray(),
            ".backup/init" to "orig".toByteArray(),
            "overlay.d/sepolicy.rule" to ByteArray(0)
        ))
        val r = RootProviderScanner.scan(bootImage(ByteArray(0), rd), null)
        val d = r.detections.first { it.provider == RootProviderScanner.Provider.MAGISK }
        assertEquals(RootProviderScanner.Confidence.DEFINITE, d.confidence)
        assertTrue(r.conflict) // Magisk is a foreign root
    }

    @Test fun detectsKernelSuInBootKernel() {
        val kernel = filler(8192, "...KernelSU v1.0...", at = 100)
        val r = RootProviderScanner.scan(null, bootImage(kernel, cpio(listOf("init" to "x".toByteArray()))))
        assertTrue(r.detections.any { it.provider == RootProviderScanner.Provider.KERNELSU })
        assertTrue(r.conflict)
    }

    @Test fun detectsApatchInBootKernel() {
        val kernel = filler(8192, "kpimg KernelPatch", at = 200)
        val r = RootProviderScanner.scan(null, bootImage(kernel, cpio(listOf("init" to "x".toByteArray()))))
        assertTrue(r.detections.any { it.provider == RootProviderScanner.Provider.APATCH })
    }

    @Test fun stockImageIsClean() {
        val rd = cpio(listOf("init" to "stock android init".toByteArray(), "dev/null" to ByteArray(0)))
        val kernel = filler(8192) // no markers
        val r = RootProviderScanner.scan(bootImage(ByteArray(0), rd), bootImage(kernel, rd))
        assertTrue("stock should be clean: ${r.summary()}", r.clean)
        assertFalse(r.conflict)
    }

    @Test fun garbageImageDoesNotCrash() {
        val r = RootProviderScanner.scan(ByteArray(10) { 0 }, "not a boot image".toByteArray())
        assertNotNull(r)
        assertTrue(r.notes.isNotEmpty())
    }

    @Test fun containsAsciiWorks() {
        assertTrue(RootProviderScanner.containsAscii("xxKernelSUyy".toByteArray(), "KernelSU"))
        assertFalse(RootProviderScanner.containsAscii("xxxxx".toByteArray(), "KernelSU"))
    }
}

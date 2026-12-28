package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ModuleCodeViewerTest {

    @get:Rule val texts = EnglishTexts()

    // ---- extension / name classification ----

    @Test
    fun extensionOfParsesNames() {
        assertEquals("sh", ModuleCodeRules.extensionOf("service.sh"))
        assertEquals("prop", ModuleCodeRules.extensionOf("module.prop"))
        assertEquals("gz", ModuleCodeRules.extensionOf("a/b/c.tar.gz"))
        assertEquals("", ModuleCodeRules.extensionOf("LICENSE"))
        assertEquals("", ModuleCodeRules.extensionOf(".hidden"))
        assertEquals("", ModuleCodeRules.extensionOf("trailingdot."))
    }

    @Test
    fun nameVerdictSettlesKnownNames() {
        assertEquals(true, ModuleCodeRules.nameVerdict("customize.sh"))
        assertEquals(true, ModuleCodeRules.nameVerdict("module.prop"))
        assertEquals(true, ModuleCodeRules.nameVerdict("META-INF/com/google/android/update-binary"))
        assertEquals(true, ModuleCodeRules.nameVerdict("LICENSE"))
        assertEquals(true, ModuleCodeRules.nameVerdict("sepolicy.rule"))
        assertEquals(false, ModuleCodeRules.nameVerdict("lib/arm64/libfoo.so"))
        assertEquals(false, ModuleCodeRules.nameVerdict("icon.png"))
        assertEquals(false, ModuleCodeRules.nameVerdict("classes.dex"))
        assertEquals(null, ModuleCodeRules.nameVerdict("mysteryblob"))
        assertEquals(null, ModuleCodeRules.nameVerdict("data.unknownext"))
    }

    // ---- byte sniffing ----

    @Test
    fun sniffAcceptsPlainText() {
        assertTrue(ModuleCodeRules.looksLikeText("#!/bin/sh\necho hello\n".toByteArray()))
        assertTrue(ModuleCodeRules.looksLikeText(ByteArray(0)))
        assertTrue(ModuleCodeRules.looksLikeText("id=demo\nname=Demo\n".toByteArray()))
    }

    @Test
    fun sniffRejectsNulBytes() {
        val bin = byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 0x00, 0x02, 0x01)
        assertFalse(ModuleCodeRules.looksLikeText(bin))
        assertFalse(ModuleCodeRules.looksLikeText(byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0x00)))
    }

    @Test
    fun sniffRejectsInvalidUtf8() {
        // 0xC3 must be followed by a continuation byte; 0x28 is not one,
        // and no end-trim can rescue a failure in the middle.
        assertFalse(ModuleCodeRules.looksLikeText(byteArrayOf(0x61, 0xC3.toByte(), 0x28, 0x62)))
        // A lone Latin-1 é (0xE9) mid-string: expects continuation bytes
        // that never come, again mid-array where trims can't help.
        assertFalse(
            ModuleCodeRules.looksLikeText(
                byteArrayOf(0x63, 0x61, 0x66, 0xE9.toByte(), 0x62)
            )
        )
    }

    @Test
    fun sniffToleratesTruncatedUtf8AtWindowEnd() {
        // "fox 🦊" cut in the middle of the fox's 4-byte sequence, as a
        // 512-byte sniff window can do.
        val full = "fox 🦊".toByteArray(Charsets.UTF_8)
        val cut = full.copyOf(full.size - 2)
        assertTrue(ModuleCodeRules.looksLikeText(cut))
    }

    @Test
    fun classifyFallsBackToSniff() {
        assertTrue(
            ModuleCodeRules.classify(
                "extensionless",
                "#!/bin/sh\n".toByteArray()
            )
        )
        assertFalse(
            ModuleCodeRules.classify(
                "extensionless",
                byteArrayOf(0x00, 0x01, 0x02)
            )
        )
        // No bytes to sniff and no name verdict: called binary, never guessed text.
        assertFalse(ModuleCodeRules.classify("extensionless", null))
        // A name verdict wins even over contrary bytes.
        assertFalse(
            ModuleCodeRules.classify(
                "payload.so",
                "just text".toByteArray()
            )
        )
    }

    // ---- hashing ----

    @Test
    fun sha256HexMatchesKnownVectors() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            ModuleCodeRules.sha256Hex(ByteArray(0))
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ModuleCodeRules.sha256Hex("abc".toByteArray())
        )
    }

    @Test
    fun isSha256HexValidatesShape() {
        assertTrue(
            ModuleCodeRules.isSha256Hex(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
            )
        )
        assertFalse(ModuleCodeRules.isSha256Hex("ba7816bf"))
        assertFalse(
            ModuleCodeRules.isSha256Hex(
                "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD"
            )
        )
        assertFalse(ModuleCodeRules.isSha256Hex(""))
    }

    // ---- size formatting ----

    @Test
    fun formatSizeIsStable() {
        assertEquals("size unknown", ModuleCodeRules.formatSize(-1))
        assertEquals("0 B", ModuleCodeRules.formatSize(0))
        assertEquals("512 B", ModuleCodeRules.formatSize(512))
        assertEquals("1.0 KB", ModuleCodeRules.formatSize(1024))
        assertEquals("1.5 KB", ModuleCodeRules.formatSize(1536))
        assertEquals("2.0 MB", ModuleCodeRules.formatSize(2L * 1024 * 1024))
    }

    // ---- listing model ----

    @Test
    fun buildListingSortsAndDropsBlanks() {
        val listing = ModuleCodeRules.buildListing(
            listOf(
                ModuleCodeRules.RawEntry("service.sh", 120, true, "aa"),
                ModuleCodeRules.RawEntry("", 5, true, "bb"),
                ModuleCodeRules.RawEntry("module.prop", 90, true, "cc"),
                ModuleCodeRules.RawEntry("lib/x.so", 4000, false, "dd"),
                ModuleCodeRules.RawEntry("  ", 5, false, "ee")
            )
        )
        assertEquals(
            listOf("lib/x.so", "module.prop", "service.sh"),
            listing.map { it.path }
        )
        val so = listing.first { it.path == "lib/x.so" }
        assertFalse(so.isText)
        assertEquals(4000L, so.sizeBytes)
        assertEquals("dd", so.sha256)
    }

    @Test
    fun buildListingOfEmptyIsEmpty() {
        assertTrue(ModuleCodeRules.buildListing(emptyList()).isEmpty())
    }
}

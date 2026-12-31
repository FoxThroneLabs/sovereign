package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decoding capability masks and parsing the inspector's /proc output. */
class CapabilityCoreTest {

    @Test fun maskParsing() {
        assertEquals(0L, CapabilityCore.parseMask("0000000000000000"))
        assertEquals(1L, CapabilityCore.parseMask("1"))
        assertEquals(0xffL, CapabilityCore.parseMask("0xff"))
        assertNull(CapabilityCore.parseMask(""))
        assertNull(CapabilityCore.parseMask("zz"))
        assertNull(CapabilityCore.parseMask("1".repeat(17)))
    }

    @Test fun fullMaskCoversAllNames() {
        // 41 known caps -> bits 0..40 set.
        assertEquals(41, CapabilityCore.NAMES.size)
        assertEquals((1L shl 41) - 1, CapabilityCore.FULL_MASK)
        assertTrue(CapabilityCore.isFullRoot(CapabilityCore.FULL_MASK))
        assertTrue(CapabilityCore.isFullRoot(-1L)) // all 64 bits -> still full root
    }

    @Test fun namesAreInBitOrder() {
        assertEquals(listOf("CHOWN"), CapabilityCore.names(1L))
        assertEquals(listOf("SETUID"), CapabilityCore.names(1L shl 7))
        assertEquals(listOf("CHOWN", "SYS_ADMIN"), CapabilityCore.names(1L or (1L shl 21)))
    }

    @Test fun unknownBitsAreLabelled() {
        assertEquals(listOf("CAP_50"), CapabilityCore.names(1L shl 50))
    }

    @Test fun partialRootIsNotFull() {
        val mask = 1L or (1L shl 7) or (1L shl 21) // chown + setuid + sys_admin
        assertFalse(CapabilityCore.isFullRoot(mask))
        assertEquals(3, CapabilityCore.names(mask).size)
    }

    private val full = "000001ffffffffff"

    /** Shape seen on the Pixel 7: the root shell's parent is magiskd, only the pipes tie it to the app. */
    @Test fun rootShellIsTiedToTheAppByItsPipes() {
        val s = CapabilityCore.parseSessions("""
            U 10889 pipe:[111] pipe:[112] pipe:[112]
            U 10500 pipe:[211] pipe:[212] pipe:[213]
            R 11878 942 u:r:magisk:s0 $full sh pipe:[111] pipe:[112] pipe:[112]
            R 11900 11878 u:r:magisk:s0 $full logcat /dev/null /dev/null /dev/null
            R 14759 1 u:r:magisk:s0 00000000000000c0 sovereign_shizu /dev/null /dev/null /dev/null
            END
        """.trimIndent())
        assertEquals(listOf(10889, 10889, null), s.map { it.ownerUid })
        assertEquals(listOf("sh", "logcat", "sovereign_shizu"), s.map { it.name })
        assertEquals(listOf(true, true, false), s.map { it.fullRoot })
        assertEquals(listOf("SETGID", "SETUID"), s[2].caps)
    }

    @Test fun sharedPlacesDontTieAnything() {
        val s = CapabilityCore.parseSessions("U 10889 /dev/null /dev/pts/0\nR 5 942 u:r:magisk:s0 1 sh /dev/null /dev/pts/0\nEND")
        assertNull(s.single().ownerUid)
    }

    @Test fun brokenLinesAreSkipped() {
        assertTrue(CapabilityCore.parseSessions("").isEmpty())
        assertTrue(CapabilityCore.parseSessions("R 5 1 u:r:su:s0\nR x 1 u:r:su:s0 1 sh\nR 5 1 u:r:su:s0 zz sh\nU\nEND").isEmpty())
    }

    @Test fun theScanIsAValidShellText() {
        val p = ProcessBuilder("sh", "-n", "-c", RootProfiles.SCAN).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals(out, 0, p.waitFor())
    }
}

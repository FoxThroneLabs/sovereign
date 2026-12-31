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

    @Test fun statusParsing() {
        val status = """
            Name:   sh
            Uid:    10234   10234   10234   10234
            CapEff: 000001ffffffffff
            CapBnd: 000001ffffffffff
        """.trimIndent()
        assertEquals("000001ffffffffff", CapabilityCore.capEffFromStatus(status))
        assertEquals(10234, CapabilityCore.uidFromStatus(status))
        assertTrue(CapabilityCore.isFullRoot(CapabilityCore.parseMask(CapabilityCore.capEffFromStatus(status)!!)!!))
    }

    @Test fun statusMissingLines() {
        assertNull(CapabilityCore.capEffFromStatus("Name: sh"))
        assertNull(CapabilityCore.uidFromStatus("Name: sh"))
    }

    @Test fun sessionsParsing() {
        val out = """
            PID 4321
            CTX u:r:magisk:s0
            CAP 000001ffffffffff
            PID 4400
            CTX u:r:untrusted_app:s0
            CAP 00000000000000c0
        """.trimIndent()
        val s = CapabilityCore.parseSessions(out)
        assertEquals(2, s.size)
        assertEquals(4321, s[0].pid)
        assertEquals("u:r:magisk:s0", s[0].context)
        assertTrue(s[0].fullRoot)
        assertFalse(s[1].fullRoot)
        // 0xc0 = bits 6,7 = SETGID + SETUID
        assertEquals(listOf("SETGID", "SETUID"), s[1].caps)
    }

    @Test fun sessionsWithOwnerAttribution() {
        val out = """
            PID 4321
            CTX u:r:magisk:s0
            APP 10234
            CAP 000001ffffffffff
            PID 4400
            CTX u:r:su:s0
            CAP 1
        """.trimIndent()
        val s = CapabilityCore.parseSessions(out)
        assertEquals(2, s.size)
        assertEquals(10234, s[0].ownerUid)
        assertNull(s[1].ownerUid)
    }

    @Test fun ownerBelowAppRangeIsDropped() {
        val out = "PID 9\nCTX u:r:magisk:s0\nAPP 2000\nCAP 1\n"
        assertNull(CapabilityCore.parseSessions(out)[0].ownerUid)
    }

    @Test fun sessionsSkipIncomplete() {
        // A PID with no CAP line is dropped; blank lines are ignored.
        val out = "PID 1\nCTX x\n\nPID 2\nCTX y\nCAP 1\n"
        val s = CapabilityCore.parseSessions(out)
        assertEquals(1, s.size)
        assertEquals(2, s[0].pid)
    }

    @Test fun sessionsEmpty() {
        assertTrue(CapabilityCore.parseSessions("").isEmpty())
    }
}

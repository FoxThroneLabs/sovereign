package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MagiskQuietTest {
    @Test
    fun anAllowedAppIsQuietAndTheOthersAreNot() {
        assertTrue(MagiskGrants.policyRow(10885, MagiskGrants.ALLOW).endsWith("VALUES (10885,2,0,0,0)"))
        assertTrue(MagiskGrants.policyRow(10885, MagiskGrants.ALLOW, 99L).endsWith("VALUES (10885,2,99,0,0)"))
        assertTrue(MagiskGrants.policyRow(10885, MagiskGrants.QUERY).endsWith("VALUES (10885,0,0,1,1)"))
        assertTrue(MagiskGrants.policyRow(10885, MagiskGrants.DENY, -5L).endsWith("VALUES (10885,1,0,1,1)"))
    }

    @Test
    fun theCleanUpTouchesOnlyAllowedApps() {
        assertEquals(1, Regex("policy=2").findAll(MagiskGrants.QUIET_ALLOWED).count())
        assertTrue("policy=0" !in MagiskGrants.QUIET_ALLOWED)
    }
}

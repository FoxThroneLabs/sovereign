package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Replies shaped like sovereignd v0.9.0's cmd_rescue_status / cmd_rescue_clear. */
class RescueEngineTest {

    @Test
    fun parsesDegradedStatusWithRecord() {
        val reply = "ok {\"degraded\":true,\"boot_count\":0,\"skip_next_boot\":false," +
            "\"state_dir\":\"/metadata/sovereign\",\"record\":{\"version\":1,\"reason\":\"boot-counter\"," +
            "\"at\":1765000000,\"failed_boots\":3,\"suspect_id\":\"bad_mod\",\"suspect_stage\":\"post-fs-data\"," +
            "\"completed_phase\":null,\"auto_disabled\":[\"bad_mod\",\"good_mod\"],\"kmsg_saved\":true}," +
            "\"timeout_disabled\":[],\"legacy_degraded\":false,\"daemon_degraded\":true}"
        val s = RescueEngine.parseStatus(reply)
        assertNotNull(s)
        s!!
        assertTrue(s.degraded)
        assertEquals(0, s.bootCount)
        val r = s.record!!
        assertEquals("boot-counter", r.reason)
        assertEquals(1765000000L, r.at)
        assertEquals(3, r.failedBoots)
        assertEquals("bad_mod", r.suspectId)
        assertEquals("post-fs-data", r.suspectStage)
        assertNull(r.completedPhase)
        assertEquals(listOf("bad_mod", "good_mod"), r.autoDisabled)
        assertTrue(r.kmsgSaved)
    }

    @Test
    fun parsesNormalStatus() {
        val reply = "ok {\"degraded\":false,\"boot_count\":1,\"skip_next_boot\":true," +
            "\"state_dir\":\"/data/adb/sovereign/rescue\",\"record\":null," +
            "\"timeout_disabled\":[\"slow_mod\"],\"legacy_degraded\":false,\"daemon_degraded\":false}"
        val s = RescueEngine.parseStatus(reply)!!
        assertFalse(s.degraded)
        assertEquals(1, s.bootCount)
        assertTrue(s.skipNextBoot)
        assertNull(s.record)
        assertEquals(listOf("slow_mod"), s.timeoutDisabled)
    }

    @Test
    fun legacyFlagCountsAsDegraded() {
        val s = RescueEngine.parseStatus(
            "ok {\"degraded\":false,\"boot_count\":null,\"skip_next_boot\":false,\"record\":null," +
                "\"timeout_disabled\":[],\"legacy_degraded\":true,\"daemon_degraded\":false}"
        )!!
        assertTrue(s.degraded)
        assertNull(s.bootCount)
    }

    @Test
    fun errorsAndJunkGiveNull() {
        assertNull(RescueEngine.parseStatus("err unknown command"))
        assertNull(RescueEngine.parseStatus("ok not-json"))
    }

    @Test
    fun parsesClearReplies() {
        assertEquals(listOf("a", "b"), RescueEngine.parseClearReply("ok cleared reenabled=a,b"))
        assertEquals(emptyList<String>(), RescueEngine.parseClearReply("ok cleared reenabled="))
        assertNull(RescueEngine.parseClearReply("err invalid-args"))
        assertNull(RescueEngine.parseClearReply(null))
    }
}

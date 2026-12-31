package com.sovereign.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure brain of Root Profiles: validation, JSON round-trips, and the plan. */
class RootProfilesCoreTest {
    private val ALLOW = MagiskGrants.ALLOW
    private val DENY = MagiskGrants.DENY
    private val QUERY = MagiskGrants.QUERY
    private val NOW = 1_000_000L

    private fun t(
        grant: RootProfilesCore.Grant,
        expiry: Int = 0,
        hide: Boolean = false,
        notify: Boolean = false,
    ) = RootProfilesCore.Template("x", "X", grant, expiry, hide, notify)

    private fun state(policy: Int, until: Long = 0L, hidden: Boolean = false, watched: Boolean = false) =
        RootProfilesCore.AppState(policy, until, hidden, watched)

    // ---- validation & slugs ----

    @Test fun nameValidation() {
        assertTrue(RootProfilesCore.validName("Trusted apps"))
        assertFalse(RootProfilesCore.validName(""))
        assertFalse(RootProfilesCore.validName("   "))
        assertFalse(RootProfilesCore.validName("x".repeat(41)))
        assertTrue(RootProfilesCore.validName("x".repeat(40)))
    }

    @Test fun slugsAreUniqueAndSafe() {
        assertEquals("my-apps", RootProfilesCore.slug("My Apps!!", emptySet()))
        assertEquals("my-apps-2", RootProfilesCore.slug("My Apps", setOf("my-apps")))
        assertEquals("my-apps-3", RootProfilesCore.slug("My Apps", setOf("my-apps", "my-apps-2")))
        // A name with no usable characters still yields a key.
        assertEquals("profile", RootProfilesCore.slug("!!!", emptySet()))
    }

    // ---- JSON round-trips ----

    @Test fun templateJsonRoundTrip() {
        val orig = RootProfilesCore.Template("sess", "One hour", RootProfilesCore.Grant.ALLOW, 1, true, true)
        val back = RootProfilesCore.parseTemplate(RootProfilesCore.templateToJson(orig))!!
        assertEquals(orig.copy(builtIn = false), back)
    }

    @Test fun parseTemplateRejectsJunk() {
        assertNull(RootProfilesCore.parseTemplate(JSONObject("""{"name":"x","grant":"ALLOW"}""")))   // no id
        assertNull(RootProfilesCore.parseTemplate(JSONObject("""{"id":"a","grant":"ALLOW"}""")))     // no name
        assertNull(RootProfilesCore.parseTemplate(JSONObject("""{"id":"a","name":"x","grant":"ZZ"}""")))
    }

    @Test fun templateListRoundTripDropsBuiltIns() {
        val list = listOf(
            RootProfilesCore.Template("u1", "Mine", RootProfilesCore.Grant.DENY),
            RootProfilesCore.Template("trusted", "built", RootProfilesCore.Grant.ALLOW, builtIn = true),
        )
        val back = RootProfilesCore.parseTemplates(RootProfilesCore.templatesToJson(list))
        assertEquals(1, back.size)
        assertEquals("u1", back[0].id)
    }

    @Test fun emptyAndBadTemplatesJsonAreEmpty() {
        assertTrue(RootProfilesCore.parseTemplates("").isEmpty())
        assertTrue(RootProfilesCore.parseTemplates("not json").isEmpty())
    }

    @Test fun assignmentsRoundTrip() {
        val m = mapOf("com.a" to "trusted", "com.b" to "locked")
        assertEquals(m, RootProfilesCore.parseAssignments(RootProfilesCore.assignmentsToJson(m)))
        assertTrue(RootProfilesCore.parseAssignments("").isEmpty())
        assertTrue(RootProfilesCore.parseAssignments("{bad").isEmpty())
    }

    // ---- built-ins ----

    @Test fun startersAreDistinctBuiltIns() {
        val s = RootProfilesCore.starterTemplates()
        assertEquals(4, s.size)
        assertTrue(s.all { it.builtIn })
        assertEquals(s.size, s.map { it.id }.toSet().size)
    }

    @Test fun allTemplatesPutsBuiltInsFirstAndDropsIdClash() {
        val user = listOf(
            RootProfilesCore.Template("trusted", "my trusted", RootProfilesCore.Grant.DENY), // clashes a built-in
            RootProfilesCore.Template("mine", "Mine", RootProfilesCore.Grant.ALLOW),
        )
        val all = RootProfilesCore.allTemplates(user)
        assertEquals(RootProfilesCore.starterTemplates().size + 1, all.size)
        assertEquals("trusted", all[0].id)
        assertEquals(RootProfilesCore.Grant.ALLOW, all.first { it.id == "trusted" }.grant) // built-in won
        assertTrue(all.any { it.id == "mine" })
    }

    // ---- plan: ALLOW forever ----

    @Test fun allowForeverFromQueryGrantsForever() {
        val p = RootProfilesCore.plan(t(RootProfilesCore.Grant.ALLOW), state(QUERY), NOW)
        assertEquals(listOf(RootProfilesCore.Action.SetPolicy(ALLOW, 0L)), p)
    }

    @Test fun allowForeverAlreadyForeverIsNoOp() {
        assertTrue(RootProfilesCore.plan(t(RootProfilesCore.Grant.ALLOW), state(ALLOW, 0L), NOW).isEmpty())
    }

    @Test fun allowForeverReplacesTimedGrant() {
        val p = RootProfilesCore.plan(t(RootProfilesCore.Grant.ALLOW), state(ALLOW, NOW + 500), NOW)
        assertEquals(listOf(RootProfilesCore.Action.SetPolicy(ALLOW, 0L)), p)
    }

    // ---- plan: ALLOW timed ----

    @Test fun allowTimedFromQuerySetsFutureWindow() {
        val p = RootProfilesCore.plan(t(RootProfilesCore.Grant.ALLOW, expiry = 2), state(QUERY), NOW)
        assertEquals(listOf(RootProfilesCore.Action.SetPolicy(ALLOW, NOW + 7200L)), p)
    }

    @Test fun allowTimedStillActiveIsNoOp() {
        // A timed grant with a future window is satisfied; re-apply must not reset the clock.
        assertTrue(RootProfilesCore.plan(t(RootProfilesCore.Grant.ALLOW, expiry = 2), state(ALLOW, NOW + 50), NOW).isEmpty())
    }

    @Test fun allowTimedLapsedIsRefreshed() {
        // A forever grant (until=0) does not satisfy a timed template.
        val p = RootProfilesCore.plan(t(RootProfilesCore.Grant.ALLOW, expiry = 2), state(ALLOW, 0L), NOW)
        assertEquals(listOf(RootProfilesCore.Action.SetPolicy(ALLOW, NOW + 7200L)), p)
    }

    // ---- plan: DENY / ASK ----

    @Test fun denyFromAllow() {
        val p = RootProfilesCore.plan(t(RootProfilesCore.Grant.DENY), state(ALLOW), NOW)
        assertEquals(listOf(RootProfilesCore.Action.SetPolicy(DENY, 0L)), p)
    }

    @Test fun askFromAllowSetsQueryAndWatches() {
        val p = RootProfilesCore.plan(t(RootProfilesCore.Grant.ASK), state(ALLOW, watched = false), NOW)
        assertEquals(
            listOf(RootProfilesCore.Action.SetPolicy(QUERY, 0L), RootProfilesCore.Action.WatchOn),
            p,
        )
    }

    @Test fun askAlreadyQueryButWatchedIsNoOp() {
        assertTrue(RootProfilesCore.plan(t(RootProfilesCore.Grant.ASK), state(QUERY, watched = true), NOW).isEmpty())
    }

    // ---- plan: hide + notify ----

    @Test fun hideAddedAndRemoved() {
        val add = RootProfilesCore.plan(t(RootProfilesCore.Grant.DENY, hide = true), state(DENY, hidden = false), NOW)
        assertEquals(listOf(RootProfilesCore.Action.Deny(true)), add)
        val rm = RootProfilesCore.plan(t(RootProfilesCore.Grant.DENY, hide = false), state(DENY, hidden = true), NOW)
        assertEquals(listOf(RootProfilesCore.Action.Deny(false)), rm)
    }

    @Test fun notifyOnlyWatchesWhenNotAlready() {
        val p = RootProfilesCore.plan(t(RootProfilesCore.Grant.ALLOW, notify = true), state(QUERY, watched = false), NOW)
        assertTrue(p.contains(RootProfilesCore.Action.WatchOn))
        val p2 = RootProfilesCore.plan(t(RootProfilesCore.Grant.ALLOW, notify = true), state(ALLOW, 0L, watched = true), NOW)
        assertFalse(p2.contains(RootProfilesCore.Action.WatchOn))
    }

    @Test fun lockedPresetOnAnOpenApp() {
        // "No root, and hidden" on an app that currently holds root, not hidden.
        val locked = RootProfilesCore.starterTemplates().first { it.id == "locked" }
        val p = RootProfilesCore.plan(locked, state(ALLOW, 0L, hidden = false, watched = true), NOW)
        assertEquals(
            listOf(RootProfilesCore.Action.SetPolicy(DENY, 0L), RootProfilesCore.Action.Deny(true)),
            p,
        )
    }

    @Test fun isAppliedMatchesEmptyPlan() {
        val tt = t(RootProfilesCore.Grant.ALLOW)
        assertTrue(RootProfilesCore.isApplied(tt, state(ALLOW, 0L), NOW))
        assertFalse(RootProfilesCore.isApplied(tt, state(DENY), NOW))
    }
}

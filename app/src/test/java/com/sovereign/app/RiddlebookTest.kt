package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RiddlebookTest {

    // ---- The bundled pack (parsed through the one true parser) ----

    @Test
    fun bundledPackParsesWithFiveUniqueEntriesAndAllTiersWritten() {
        val pack = RiddlebookPacks.bundled()
        assertTrue(pack != null)
        pack!!
        assertEquals(5, pack.entries.size)
        assertEquals(pack.entries.map { it.id }.distinct().size, pack.entries.size)
        for (entry in pack.entries) {
            assertTrue(entry.whisper.isNotBlank())
            assertTrue(entry.riddle.isNotBlank())
            assertTrue(entry.nudge.isNotBlank())
        }
    }

    @Test
    fun bundledPackShipsTheCurrentFiveEggs() {
        val names = RiddlebookPacks.bundled()!!.entries.map { it.eggName }
        assertEquals(
            listOf("Winking Fox", "Sage's Secret", "Court Summons", "Lineage Erasure", "Sleeping Fox"),
            names
        )
    }

    @Test
    fun bundledPackMatchesTheLiveSet() {
        val pack = RiddlebookPacks.bundled()!!
        assertEquals(RiddlebookSets.CURRENT_SET_ID, pack.setId)
        assertEquals(
            pack,
            RiddlebookResolver.resolve(RiddlebookSets.CURRENT_SET_ID, listOf(pack))
        )
    }

    // ---- Tier unlock rules ----

    @Test
    fun whisperIsAlwaysUnlocked() {
        assertTrue(RiddlebookRules.isUnlocked(HintTier.WHISPER, RiddlebookRules.NONE_OPENED))
        assertTrue(RiddlebookRules.isUnlocked(HintTier.WHISPER, 2))
    }

    @Test
    fun tiersUnlockInOrder() {
        val none = RiddlebookRules.NONE_OPENED
        assertFalse(RiddlebookRules.isUnlocked(HintTier.RIDDLE, none))
        assertFalse(RiddlebookRules.isUnlocked(HintTier.NUDGE, none))

        val afterWhisper = RiddlebookRules.openTier(none, HintTier.WHISPER)
        assertEquals(HintTier.WHISPER.ordinal, afterWhisper)
        assertTrue(RiddlebookRules.isUnlocked(HintTier.RIDDLE, afterWhisper))
        assertFalse(RiddlebookRules.isUnlocked(HintTier.NUDGE, afterWhisper))

        val afterRiddle = RiddlebookRules.openTier(afterWhisper, HintTier.RIDDLE)
        assertEquals(HintTier.RIDDLE.ordinal, afterRiddle)
        assertTrue(RiddlebookRules.isUnlocked(HintTier.NUDGE, afterRiddle))
    }

    @Test
    fun openingALockedTierChangesNothing() {
        val none = RiddlebookRules.NONE_OPENED
        assertEquals(none, RiddlebookRules.openTier(none, HintTier.RIDDLE))
        assertEquals(none, RiddlebookRules.openTier(none, HintTier.NUDGE))
        assertEquals(0, RiddlebookRules.openTier(0, HintTier.NUDGE))
    }

    @Test
    fun reopeningAnEarlierTierKeepsProgress() {
        assertEquals(2, RiddlebookRules.openTier(2, HintTier.WHISPER))
        assertTrue(RiddlebookRules.isOpened(HintTier.NUDGE, 2))
        assertFalse(RiddlebookRules.isOpened(HintTier.RIDDLE, 0))
    }

    // ---- Universal pack matching ----

    private fun pack(setId: String, version: Int, id: String = "pack-$setId-$version") =
        RiddlePack(
            id = id,
            setId = setId,
            version = version,
            title = "Pack $version",
            setLabel = "",
            entries = listOf(
                RiddleEntry("egg-1", "Egg One", "w", "r", "n")
            )
        )

    @Test
    fun resolverServesOnlyTheLiveSet() {
        val stale = pack("set-2026-11", 9)
        val live = pack(RiddlebookSets.CURRENT_SET_ID, 1)
        assertEquals(
            live,
            RiddlebookResolver.resolve(RiddlebookSets.CURRENT_SET_ID, listOf(stale, live))
        )
    }

    @Test
    fun resolverReturnsNullWhenNoPackMatches() {
        val stale = pack("set-2026-11", 9)
        assertNull(
            RiddlebookResolver.resolve(RiddlebookSets.CURRENT_SET_ID, listOf(stale))
        )
        assertNull(RiddlebookResolver.resolve(RiddlebookSets.CURRENT_SET_ID, emptyList()))
    }

    @Test
    fun resolverPrefersTheNewestEditionOfTheLiveSet() {
        val v1 = pack(RiddlebookSets.CURRENT_SET_ID, 1)
        val v2 = pack(RiddlebookSets.CURRENT_SET_ID, 2)
        assertEquals(
            v2,
            RiddlebookResolver.resolve(RiddlebookSets.CURRENT_SET_ID, listOf(v1, v2))
        )
        assertEquals(
            v2,
            RiddlebookResolver.resolve(RiddlebookSets.CURRENT_SET_ID, listOf(v2, v1))
        )
    }

    // ---- Parser discipline ----

    @Test
    fun parserRejectsMalformedPacks() {
        assertNull(RiddlePackParser.parse("not json"))
        assertNull(RiddlePackParser.parse("{}"))
        // An entry with a missing tier is no pack at all.
        assertNull(
            RiddlePackParser.parse(
                """{"pack":{"id":"x","set_id":"set-2026-12","title":"X"},
                   "riddles":[{"id":"a","egg":"A","whisper":"w","riddle":"r"}]}"""
            )
        )
        // Duplicate egg IDs are rejected.
        assertNull(
            RiddlePackParser.parse(
                """{"pack":{"id":"x","set_id":"set-2026-12","title":"X"},
                   "riddles":[
                     {"id":"a","egg":"A","whisper":"w","riddle":"r","nudge":"n"},
                     {"id":"a","egg":"B","whisper":"w","riddle":"r","nudge":"n"}]}"""
            )
        )
    }

    @Test
    fun parserReadsThePublishedFormat() {
        val parsed = RiddlePackParser.parse(
            """{"pack":{"id":"first-set","lane":"foxlink","set_id":"set-2026-12",
               "set_label":"The five who were here first","title":"The First Set","version":3},
               "riddles":[{"id":"egg-1","egg":"Egg One","whisper":"w1","riddle":"r1","nudge":"n1"}]}"""
        )
        assertTrue(parsed != null)
        parsed!!
        assertEquals("first-set", parsed.id)
        assertEquals("set-2026-12", parsed.setId)
        assertEquals(3, parsed.version)
        assertEquals("The First Set", parsed.title)
        assertEquals("The five who were here first", parsed.setLabel)
        assertEquals("Egg One", parsed.entries.single().eggName)
        assertEquals("n1", parsed.entries.single().textFor(HintTier.NUDGE))
    }

    // ---- Feed catalog scan ----

    @Test
    fun catalogScanFindsTheRiddlebookPackUrl() {
        val catalog = """{"modules":[
            {"id":"battery-guardian","update_url":"https://example.com/bg.json"},
            {"id":"riddlebook","lane":"foxlink","version_code":1,
             "update_url":"https://example.com/riddlebook/pack.json",
             "zip_url":"https://example.com/riddlebook.zip"}
        ]}"""
        assertEquals(
            "https://example.com/riddlebook/pack.json",
            RiddlebookRepository.catalogPackUrl(catalog)
        )
        // No Riddlebook entry -> no URL -> bundled fallback carries the day.
        assertNull(
            RiddlebookRepository.catalogPackUrl("""{"modules":[{"id":"other"}]}""")
        )
        assertNull(RiddlebookRepository.catalogPackUrl("not json"))
    }
}

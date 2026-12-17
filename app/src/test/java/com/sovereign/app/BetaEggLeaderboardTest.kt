package com.sovereign.app

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BetaEggLeaderboardTest {
    private val eastern: TimeZone = TimeZone.getTimeZone("America/New_York")

    private fun localMs(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0, second: Int = 0): Long {
        val cal = Calendar.getInstance(eastern)
        cal.clear()
        cal.set(year, month - 1, day, hour, minute, second)
        return cal.timeInMillis
    }

    @Test fun doorsLeftCountsCheckedAndNeverGoesNegative() {
        assertEquals(BetaEggProgress(0, 15, false), BetaEggBoardRules.progress(emptySet(), false))
        // Unknown ids (a future hunt's doors, typos) never inflate the count.
        assertEquals(15, BetaEggBoardRules.progress(setOf("not-a-door", "also-not"), false).left)
        val all = BetaEggHunt.candidates.map { it.id }.toSet()
        assertEquals(BetaEggProgress(15, 0, true), BetaEggBoardRules.progress(all + "extra", true))
        val oneDecoy = BetaEggBoardRules.progress(setOf(BetaEggHunt.candidates.first().id), false)
        assertEquals(BetaEggProgress(1, 14, false), oneDecoy)
    }

    @Test fun realEggCountsAndLateNightOutsideItsHoursDoesNot() {
        assertTrue(BetaEggBoardRules.shouldMarkSeen(correct = true, lateNightOpen = true))
        assertTrue(BetaEggBoardRules.shouldMarkSeen(correct = true, lateNightOpen = false))
        assertTrue(BetaEggBoardRules.shouldMarkSeen(correct = false, lateNightOpen = true))
        assertFalse(BetaEggBoardRules.shouldMarkSeen(correct = false, lateNightOpen = false))
        // foundReal is driven by the worker-confirmed win, not by a door id.
        assertEquals(
            BetaEggProgress(1, 14, true),
            BetaEggBoardRules.progress(setOf(BetaEggHunt.candidates.first().id), foundReal = true)
        )
    }

    @Test fun countdownRunsToEndOfDecemberLocalTime() {
        // Dec 10 noon local -> 21 days, 12 hours to Jan 1 midnight local.
        assertEquals(
            BetaEggCountdown(false, 21, 12, 0),
            BetaEggBoardRules.countdown(localMs(2026, 12, 10, 12), eastern)
        )
        assertEquals(
            BetaEggCountdown(false, 0, 0, 1),
            BetaEggBoardRules.countdown(localMs(2026, 12, 31, 23, 59, 30), eastern)
        )
        assertEquals(localMs(2027, 1, 1), BetaEggBoardRules.huntEndMs(eastern))
    }

    @Test fun monthRolloverClosesInsteadOfGoingNegativeOrInventingAHunt() {
        assertEquals(
            BetaEggCountdown(true, 0, 0, 0),
            BetaEggBoardRules.countdown(localMs(2027, 1, 1), eastern)
        )
        assertEquals(
            BetaEggCountdown(true, 0, 0, 0),
            BetaEggBoardRules.countdown(localMs(2027, 3, 15, 9), eastern)
        )
    }

    @Test fun usernameValidationMirrorsTheWorker() {
        assertEquals("fox.throne_1", BetaEggBoardRules.cleanDiscordUsername("  @Fox.Throne_1 "))
        assertEquals("ab", BetaEggBoardRules.cleanDiscordUsername("@@ab"))
        assertNull(BetaEggBoardRules.cleanDiscordUsername("a"))
        assertNull(BetaEggBoardRules.cleanDiscordUsername("a".repeat(33)))
        assertNull(BetaEggBoardRules.cleanDiscordUsername("fox..throne"))
        assertNull(BetaEggBoardRules.cleanDiscordUsername(".fox"))
        assertNull(BetaEggBoardRules.cleanDiscordUsername("fox."))
        assertNull(BetaEggBoardRules.cleanDiscordUsername("fox throne"))
        assertNull(BetaEggBoardRules.cleanDiscordUsername("fox#1234"))
        assertTrue(BetaEggBoardRules.validSetId(BetaEggBoardRules.SET_ID))
        assertFalse(BetaEggBoardRules.validSetId("-beta"))
        assertTrue(BetaEggBoardRules.validInstallId("123e4567-e89b-12d3-a456-426614174000"))
        assertFalse(BetaEggBoardRules.validInstallId("short"))
    }

    @Test fun usernamePickerErrorsAreHelpfulAndMatchWorkerShape() {
        assertNull(BetaEggBoardRules.discordUsernameError("  @Fox.Throne_1 "))
        assertEquals("Enter your Discord username.", BetaEggBoardRules.discordUsernameError("  @ "))
        assertTrue(BetaEggBoardRules.discordUsernameError("a")!!.contains("at least 2"))
        assertTrue(BetaEggBoardRules.discordUsernameError("a".repeat(33))!!.contains("32"))
        assertTrue(BetaEggBoardRules.discordUsernameError("fox..throne")!!.contains("Dots"))
        assertTrue(BetaEggBoardRules.discordUsernameError(".fox")!!.contains("Dots"))
        assertTrue(BetaEggBoardRules.discordUsernameError("fox throne")!!.contains("no spaces"))
        // Control characters and other symbols never become a saved name.
        assertNull(BetaEggBoardRules.cleanDiscordUsername("fox\u0000throne"))
        assertTrue(BetaEggBoardRules.discordUsernameError("fox#1234")!!.contains("only letters"))
    }

    @Test fun usernamePickerCopyNeverClaimsAccountReservationOrServerRename() {
        assertTrue(BetaEggBoardRules.USERNAME_LOCAL_ONLY.contains("not an account"))
        assertTrue(BetaEggBoardRules.USERNAME_LOCAL_ONLY.contains("not verified or reserved"))
        assertTrue(
            BetaEggBoardRules.USERNAME_CLAIM_ALREADY_SUBMITTED
                .contains("does not change the name already sent")
        )
    }

    @Test fun realEggSaysItIsTheCorrectOnePlainly() {
        assertEquals("REAL EGG FOUND", BetaEggBoardRules.REAL_EGG_HEADLINE)
        assertTrue(BetaEggBoardRules.REAL_EGG_LINE.contains("one real egg"))
        assertTrue(BetaEggBoardRules.REAL_EGG_LINE.contains("14 doors are hollow"))
        assertTrue(BetaEggBoardRules.REAL_EGG_CLAIM_NEXT.contains("claim your leaderboard"))
    }

    @Test fun leaderboardParsesRealWinnersInRankOrder() {
        val body = """{"ok":true,"live":true,"setId":"beta-2026-12","winners":[
            {"rank":2,"discordUsername":"second_fox","claimedAt":"2026-12-12T15:00:00.000Z"},
            {"rank":1,"discordUsername":"first_fox","claimedAt":"2026-12-11T15:00:00.000Z"}]}"""
        val loaded = BetaEggBoardRules.parseLeaderboard(200, body) as BetaEggBoardResult.Loaded
        assertTrue(loaded.board.live)
        assertEquals(listOf(1, 2), loaded.board.winners.map { it.rank })
        assertEquals("first_fox", loaded.board.winners[0].discordUsername)
    }

    @Test fun leaderboardHonestStates() {
        // Unknown/undeployed: 404 and non-JSON are "isn't live yet", not errors.
        assertTrue(BetaEggBoardRules.parseLeaderboard(404, "not found") is BetaEggBoardResult.NotLive)
        assertTrue(BetaEggBoardRules.parseLeaderboard(200, "<html>") is BetaEggBoardResult.NotLive)
        // Worker unknown set: 200, live:false, empty.
        val unknown = BetaEggBoardRules.parseLeaderboard(
            200, """{"ok":true,"live":false,"setId":"beta-2026-12","winners":[]}"""
        ) as BetaEggBoardResult.Loaded
        assertFalse(unknown.board.live)
        assertTrue(unknown.board.winners.isEmpty())
        // Live and empty is a real empty board.
        val empty = BetaEggBoardRules.parseLeaderboard(
            200, """{"ok":true,"live":true,"setId":"beta-2026-12","winners":[]}"""
        ) as BetaEggBoardResult.Loaded
        assertTrue(empty.board.live)
        // Closed set keeps its winners.
        val closed = BetaEggBoardRules.parseLeaderboard(
            200,
            """{"ok":true,"live":false,"setId":"beta-2026-12","winners":[
                {"rank":1,"discordUsername":"first_fox","claimedAt":"2026-12-11T15:00:00.000Z"}]}"""
        ) as BetaEggBoardResult.Loaded
        assertEquals(1, closed.board.winners.size)
        // JSON errors surface the server's message.
        val failed = BetaEggBoardRules.parseLeaderboard(
            503, """{"ok":false,"error":"kv missing","message":"Board is down."}"""
        ) as BetaEggBoardResult.Failed
        assertEquals("Board is down.", failed.message)
    }

    @Test fun claimParsingPodiumFullHasNoRank() {
        val first = BetaEggBoardRules.parseClaim(
            200,
            """{"ok":true,"rank":1,"alreadyClaimed":false,"claimedAt":"2026-12-11T15:00:00.000Z","message":"First."}"""
        )
        assertTrue(first.ok)
        assertEquals(1, first.rank)
        val full = BetaEggBoardRules.parseClaim(
            200,
            """{"ok":true,"alreadyClaimed":false,"podiumFull":true,"claimedAt":"2026-12-20T15:00:00.000Z","message":"Podium is full."}"""
        )
        assertTrue(full.ok)
        assertTrue(full.podiumFull)
        assertNull(full.rank)
        val again = BetaEggBoardRules.parseClaim(
            200, """{"ok":true,"rank":2,"alreadyClaimed":true,"message":"Already in."}"""
        )
        assertTrue(again.alreadyClaimed)
        val limited = BetaEggBoardRules.parseClaim(
            429, """{"ok":false,"error":"rate limit","message":"Slow down."}"""
        )
        assertFalse(limited.ok)
        assertEquals("Slow down.", limited.message)
        assertFalse(BetaEggBoardRules.parseClaim(404, "nope").ok)
    }

    @Test fun debugAndPublicNeverClaim() {
        assertTrue(BetaEggBoardRules.claimsEnabled("beta", debug = false))
        assertFalse(BetaEggBoardRules.claimsEnabled("beta", debug = true))
        assertFalse(BetaEggBoardRules.claimsEnabled("public", debug = false))
        assertFalse(BetaEggBoardRules.claimsEnabled("public", debug = true))
    }

    @Test fun claimedAtFormatsInLocalTime() {
        // 15:00 UTC in December is 10:00 AM Eastern.
        assertEquals("Dec 11, 10:00 AM", BetaEggBoardRules.formatClaimedAt("2026-12-11T15:00:00.000Z", eastern))
        assertEquals("", BetaEggBoardRules.formatClaimedAt("not-a-date", eastern))
    }
}

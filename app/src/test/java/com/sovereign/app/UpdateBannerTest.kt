package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateBannerTest {

    private val today = "2026-12-08"
    private val yesterday = "2026-12-07"

    @Test
    fun showsWhenNewerBuildAndNotShownToday() {
        assertTrue(UpdateBannerRules.shouldShowBanner(7, 8, yesterday, today))
    }

    @Test
    fun showsWhenNeverShownBefore() {
        assertTrue(UpdateBannerRules.shouldShowBanner(7, 8, null, today))
    }

    @Test
    fun hidesWhenAlreadyShownToday() {
        assertFalse(UpdateBannerRules.shouldShowBanner(7, 8, today, today))
    }

    @Test
    fun hidesWhenRemoteIsNotNewer() {
        assertFalse(UpdateBannerRules.shouldShowBanner(8, 8, yesterday, today))
        assertFalse(UpdateBannerRules.shouldShowBanner(8, 7, yesterday, today))
    }

    @Test
    fun hidesWhenRemoteIsNotNewerEvenIfNeverShown() {
        assertFalse(UpdateBannerRules.shouldShowBanner(8, 8, null, today))
    }

    @Test
    fun showsAgainTheNextDay() {
        assertTrue(UpdateBannerRules.shouldShowBanner(7, 8, today, "2026-12-09"))
    }

    // -- Update target selection --

    @Test
    fun targetIsDownloadWhenUrlPresent() {
        assertEquals(
            UpdateTarget.Download,
            UpdateBannerRules.updateTarget("https://example.com/app.apk", "https://example.com/releases")
        )
    }

    @Test
    fun targetIsDownloadEvenWithoutPage() {
        assertEquals(
            UpdateTarget.Download,
            UpdateBannerRules.updateTarget("https://example.com/app.apk", "")
        )
    }

    @Test
    fun targetIsBrowserWhenOnlyPagePresent() {
        assertEquals(
            UpdateTarget.Browser,
            UpdateBannerRules.updateTarget("", "https://example.com/releases")
        )
    }

    @Test
    fun targetIsNoneWhenChannelCarriesNothing() {
        assertEquals(UpdateTarget.None, UpdateBannerRules.updateTarget("", ""))
    }

    @Test
    fun browserTargetPrefersChannelPage() {
        assertEquals(
            "https://example.com/releases",
            UpdateBannerRules.browserTarget("https://example.com/releases")
        )
    }

    @Test
    fun browserTargetFallsBackToReleasesPage() {
        assertEquals(UpdateBannerRules.RELEASES_PAGE, UpdateBannerRules.browserTarget(""))
    }

    // -- Download progress --

    @Test
    fun percentIsNullWithoutATotal() {
        assertNull(UpdateBannerRules.downloadPercent(500L, 0L))
        assertNull(UpdateBannerRules.downloadPercent(500L, -1L))
    }

    @Test
    fun percentStartsAtZero() {
        assertEquals(0, UpdateBannerRules.downloadPercent(0L, 1000L))
    }

    @Test
    fun percentTracksTheStream() {
        assertEquals(25, UpdateBannerRules.downloadPercent(250L, 1000L))
        assertEquals(50, UpdateBannerRules.downloadPercent(1L, 2L))
        assertEquals(99, UpdateBannerRules.downloadPercent(999L, 1000L))
    }

    @Test
    fun percentCompletesAt100() {
        assertEquals(100, UpdateBannerRules.downloadPercent(1000L, 1000L))
    }

    @Test
    fun percentClampsOverruns() {
        assertEquals(100, UpdateBannerRules.downloadPercent(1500L, 1000L))
    }

    // -- Cached update file naming --

    @Test
    fun updateFileNameCarriesTheVersionCode() {
        assertEquals("sovereign-update-25.apk", UpdateBannerRules.updateFileName(25))
    }
}

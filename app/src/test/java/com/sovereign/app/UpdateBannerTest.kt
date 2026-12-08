package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun nextVersionBumpsLastSegment() {
        assertEquals("1.0.7", UpdateBannerRules.nextVersionName("1.0.6"))
        assertEquals("1.0.7", UpdateBannerRules.nextVersionName("1.0.6-beta"))
        assertEquals("1.1", UpdateBannerRules.nextVersionName("1.0"))
        assertEquals("3", UpdateBannerRules.nextVersionName("2"))
        assertEquals("2.10", UpdateBannerRules.nextVersionName("2.9"))
    }

    @Test
    fun nextVersionLeavesNonNumericAlone() {
        assertEquals("abc", UpdateBannerRules.nextVersionName("abc"))
    }
}

package com.sovereign.app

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
}

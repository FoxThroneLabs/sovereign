package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StockLaneTest {

    // --- Sideload Update Watch: repo parsing ---

    @Test
    fun repoSlugParsesBareSlug() {
        assertEquals("biohazard12/sovereign", parseRepoSlug("biohazard12/sovereign"))
        assertEquals("owner/repo", parseRepoSlug("  owner/repo  "))
    }

    @Test
    fun repoSlugParsesUrls() {
        assertEquals("owner/repo", parseRepoSlug("https://github.com/owner/repo"))
        assertEquals("owner/repo", parseRepoSlug("github.com/owner/repo.git"))
        assertEquals("owner/repo", parseRepoSlug("https://github.com/owner/repo/"))
    }

    @Test
    fun repoSlugRejectsJunk() {
        assertNull(parseRepoSlug(""))
        assertNull(parseRepoSlug("justonepart"))
        assertNull(parseRepoSlug("a/b/c"))
        assertNull(parseRepoSlug("https://example.com/a/b"))
        assertNull(parseRepoSlug("a b/c"))
    }

    // --- Sideload Update Watch: version comparison ---

    @Test
    fun versionsDifferIgnoresLeadingV() {
        assertFalse(versionsDiffer("1.0.3", "v1.0.3"))
        assertFalse(versionsDiffer("1.0.3", "1.0.3"))
    }

    @Test
    fun versionsDifferSpotsChanges() {
        assertTrue(versionsDiffer("1.0.3", "v1.0.4"))
        assertTrue(versionsDiffer("2.0", "1.9"))
    }

    @Test
    fun versionsDifferNeedsBothSides() {
        assertFalse(versionsDiffer("", "1.0"))
        assertFalse(versionsDiffer("1.0", ""))
        assertFalse(versionsDiffer("", ""))
    }

    // --- Privacy Diary: snapshot diffing ---

    private fun snap(pkg: String, label: String, vc: Long, perms: Set<String> = emptySet()) =
        PkgSnapshot(pkg, label, vc, perms)

    @Test
    fun diaryDiffReportsInstallUpdateRemove() {
        val old = mapOf(
            "com.alpha" to snap("com.alpha", "Alpha", 1),
            "com.beta" to snap("com.beta", "Beta", 1)
        )
        val new = mapOf(
            "com.alpha" to snap("com.alpha", "Alpha", 2),
            "com.gamma" to snap("com.gamma", "Gamma", 1)
        )
        val texts = diffSnapshots(old, new, 1000L).map { it.text }
        assertEquals(listOf("Alpha updated", "Gamma installed", "Beta removed"), texts)
    }

    @Test
    fun diaryDiffReportsPermissionChanges() {
        val fine = "android.permission.ACCESS_FINE_LOCATION"
        val camera = "android.permission.CAMERA"
        val old = mapOf("com.alpha" to snap("com.alpha", "Alpha", 1, setOf(fine)))
        val new = mapOf("com.alpha" to snap("com.alpha", "Alpha", 1, setOf(camera)))
        val texts = diffSnapshots(old, new, 1000L).map { it.text }
        assertEquals(listOf("Alpha gained Camera", "Alpha lost Access fine location"), texts)
    }

    @Test
    fun diaryDiffIsQuietWhenNothingChanged() {
        val snapshot = mapOf(
            "com.alpha" to snap("com.alpha", "Alpha", 3, setOf("android.permission.CAMERA"))
        )
        assertTrue(diffSnapshots(snapshot, snapshot, 1000L).isEmpty())
        assertTrue(diffSnapshots(emptyMap(), emptyMap(), 1000L).isEmpty())
    }

    @Test
    fun shortPermissionNameIsReadable() {
        assertEquals("Camera", shortPermissionName("android.permission.CAMERA"))
        assertEquals("Access fine location", shortPermissionName("android.permission.ACCESS_FINE_LOCATION"))
    }

    // --- Mic & Camera Log: appops parsing ---

    @Test
    fun appOpsParserFindsTimedRows() {
        val dump = """
            AppOps:
              Package com.example.cam:
                CAMERA (allow):
                  Access: [fg-s] 2026-12-08 01:02:03
              Package com.example.mic:
                RECORD_AUDIO (allow): time=+2h3m ago
        """.trimIndent()
        val camRows = parseAppOpsUsage(dump, "CAMERA", "Camera")
        assertEquals(1, camRows.size)
        assertEquals("com.example.cam", camRows[0].packageName)
        assertEquals("2026-12-08 01:02:03", camRows[0].timeText)
        assertTrue(camRows[0].sortKey > 0)
        val micRows = parseAppOpsUsage(dump, "RECORD_AUDIO", "Microphone")
        assertEquals(1, micRows.size)
        assertEquals("com.example.mic", micRows[0].packageName)
    }

    @Test
    fun appOpsParserSkipsRowsWithoutTimes() {
        val dump = """
            AppOps:
              Package com.example.plain:
                CAMERA (allow):
        """.trimIndent()
        assertTrue(parseAppOpsUsage(dump, "CAMERA", "Camera").isEmpty())
        assertTrue(parseAppOpsUsage("", "CAMERA", "Camera").isEmpty())
        assertTrue(parseAppOpsUsage("Error: exit 1", "CAMERA", "Camera").isEmpty())
    }

    // --- Housekeeping ---

    @Test
    fun capNewestFirstTrims() {
        assertEquals(listOf(1, 2, 3), capNewestFirst(listOf(1, 2, 3), 5))
        assertEquals(listOf(1, 2), capNewestFirst(listOf(1, 2, 3), 2))
    }

    @Test
    fun changelogCovers104() {
        assertTrue(whatsNewNotes("1.0.4").isNotEmpty())
        assertEquals(whatsNewNotes("1.0.4"), whatsNewNotes("1.0.4-beta"))
    }
}

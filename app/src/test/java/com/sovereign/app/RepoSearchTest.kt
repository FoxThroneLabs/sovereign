package com.sovereign.app

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RepoSearchTest {

    @get:Rule val texts = EnglishTexts()

    private val sampleIndex = """
        {
          "repo": {"name": {"en-US": "Test Repo"}, "version": 20013},
          "packages": {
            "org.example.alpha": {
              "metadata": {
                "name": {"en-US": "Alpha Files", "de": "Alpha Dateien"},
                "summary": {"en-US": "A tiny file tool"},
                "icon": {"en-US": {"name": "/org.example.alpha/en-US/icon_ab12.png", "sha256": "aa", "size": 10}},
                "license": "GPL-3.0"
              },
              "versions": {
                "hashold": {
                  "file": {"name": "/org.example.alpha_7.apk", "sha256": "oldsha", "size": 5},
                  "manifest": {"versionName": "1.0", "versionCode": 7}
                },
                "hashnew": {
                  "file": {"name": "/org.example.alpha_12.apk", "sha256": "newsha", "size": 6},
                  "manifest": {"versionName": "1.2", "versionCode": 12}
                },
                "hashmid": {
                  "file": {"name": "/org.example.alpha_9.apk", "sha256": "midsha", "size": 5},
                  "manifest": {"versionName": "1.1", "versionCode": 9}
                }
              }
            },
            "org.example.beta": {
              "metadata": {
                "name": {"fr": "Bêta Seulement"},
                "icon": {"en-US": {"name": "/org.example.beta/en-US/icon.png", "sha256": "bb", "size": 3}}
              },
              "versions": {
                "onlyhash": {
                  "file": {"name": "/org.example.beta_3.apk", "sha256": "betasha", "size": 4},
                  "manifest": {"versionName": "0.3", "versionCode": 3}
                }
              }
            },
            "org.example.empty": {
              "metadata": {"name": {"en-US": "No Versions"}},
              "versions": {}
            }
          }
        }
    """.trimIndent()

    @Test
    fun parseBuildsCompactModel() {
        val apps = RepoIndexParser.parse(StringReader(sampleIndex), FDROID_REPO)
        // The versionless package is dropped; the other two survive.
        assertEquals(2, apps.size)
        val alpha = apps.first { it.packageName == "org.example.alpha" }
        assertEquals("Alpha Files", alpha.name)
        assertEquals("A tiny file tool", alpha.summary)
        assertEquals("fdroid", alpha.repoId)
        assertEquals(
            "https://f-droid.org/repo/org.example.alpha/en-US/icon_ab12.png",
            alpha.iconUrl
        )
    }

    @Test
    fun parseSelectsHighestVersionCode() {
        val apps = RepoIndexParser.parse(StringReader(sampleIndex), FDROID_REPO)
        val alpha = apps.first { it.packageName == "org.example.alpha" }
        assertEquals(12L, alpha.version.versionCode)
        assertEquals("1.2", alpha.version.versionName)
        assertEquals("newsha", alpha.version.sha256)
        assertEquals("/org.example.alpha_12.apk", alpha.version.apkPath)
    }

    @Test
    fun parseFallsBackToAnyLocaleAndMissingFields() {
        val apps = RepoIndexParser.parse(StringReader(sampleIndex), IZZY_REPO)
        val beta = apps.first { it.packageName == "org.example.beta" }
        // No en-US name: the French name is used rather than nothing.
        assertEquals("Bêta Seulement", beta.name)
        // No summary anywhere: blank, not a crash.
        assertEquals("", beta.summary)
        // Izzy-style plain icon name hangs off the Izzy base URL.
        assertEquals(
            "https://apt.izzysoft.de/fdroid/repo/org.example.beta/en-US/icon.png",
            beta.iconUrl
        )
    }

    @Test
    fun selectCurrentVersionPicksMaxAndHandlesEmpty() {
        val v = listOf(
            RepoVersion(3, "0.3", "/a_3.apk", "s3"),
            RepoVersion(10, "1.0", "/a_10.apk", "s10"),
            RepoVersion(7, "0.7", "/a_7.apk", "s7")
        )
        assertEquals(10L, selectCurrentVersion(v)?.versionCode)
        assertNull(selectCurrentVersion(emptyList()))
    }

    @Test
    fun searchMatchesNamePackageAndSummary() {
        val apps = RepoIndexParser.parse(StringReader(sampleIndex), FDROID_REPO)
        assertEquals(
            listOf("org.example.alpha"),
            searchRepoApps(apps, "alpha files").map { it.packageName }
        )
        assertEquals(
            listOf("org.example.beta"),
            searchRepoApps(apps, "example.beta").map { it.packageName }
        )
        assertEquals(
            listOf("org.example.alpha"),
            searchRepoApps(apps, "file tool").map { it.packageName }
        )
        assertTrue(searchRepoApps(apps, "nonexistent").isEmpty())
        assertTrue(searchRepoApps(apps, "   ").isEmpty())
    }

    @Test
    fun searchRanksNameMatchesFirstAndKeepsReposSeparate() {
        val fdroidApp = RepoApp(
            repoId = "fdroid",
            packageName = "org.example.same",
            name = "Same App",
            summary = "from fdroid",
            iconUrl = null,
            version = RepoVersion(5, "1.0", "/org.example.same_5.apk", "aaa")
        )
        val izzyApp = fdroidApp.copy(
            repoId = "izzyondroid",
            summary = "from izzy"
        )
        val summaryOnly = fdroidApp.copy(
            packageName = "org.example.other",
            name = "Other",
            summary = "mentions same app here"
        )
        val results = searchRepoApps(
            listOf(summaryOnly, fdroidApp, izzyApp), "same app"
        )
        // Both repos' copies of the package appear, name matches first,
        // the summary-only match trails — nothing is merged away.
        assertEquals(3, results.size)
        assertEquals("fdroid", results[0].repoId)
        assertEquals("izzyondroid", results[1].repoId)
        assertEquals("org.example.other", results[2].packageName)
    }

    @Test
    fun installRequestCarriesRepoVerificationData() {
        val apps = RepoIndexParser.parse(StringReader(sampleIndex), IZZY_REPO)
        val beta = apps.first { it.packageName == "org.example.beta" }
        val request = beta.toInstallRequest(IZZY_REPO)
        assertEquals(
            "https://apt.izzysoft.de/fdroid/repo/org.example.beta_3.apk",
            request.apkUrl
        )
        assertEquals("betasha", request.sha256)
        assertEquals("IzzyOnDroid", request.repoDisplayName)
        assertEquals(
            "IzzyOnDroid — hash verified against the repo index",
            request.verificationLabel
        )
        assertEquals(3L, request.versionCode)
    }

    @Test
    fun hashDecisionIsExactButCaseInsensitive() {
        assertTrue(repoHashMatches("ABCDEF", "abcdef"))
        assertTrue(repoHashMatches("abcdef", "abcdef"))
        assertFalse(repoHashMatches("abcdef", "abcde0"))
        assertFalse(repoHashMatches(null, "abcdef"))
        assertFalse(repoHashMatches("abcdef", null))
        assertFalse(repoHashMatches("", ""))
    }

    @Test
    fun repoFileUrlJoinsPaths() {
        assertEquals(
            "https://f-droid.org/repo/org.adaway_61.apk",
            FDROID_REPO.fileUrl("/org.adaway_61.apk")
        )
        assertEquals(
            "https://f-droid.org/repo/org.adaway_61.apk",
            FDROID_REPO.fileUrl("org.adaway_61.apk")
        )
    }
}

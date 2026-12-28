package com.sovereign.app

import com.sovereign.app.WokeCore.By
import java.io.File
import java.nio.file.Files
import java.util.Calendar
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WokeLeftoversTest {
    // --- What woke my phone ---
    private val utc = TimeZone.getTimeZone("UTC")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0, ms: Int = 0) =
        Calendar.getInstance(utc).apply { clear(); set(y, mo - 1, d, h, mi, s) }.timeInMillis + ms
    private val now = at(2026, 12, 28, 15, 0)

    private val history = """
          12-26 04:29:13.124 TIME: 2026-12-26-04-29-13
          12-26 04:50:31.878 100 screenwake=u0a685:"com.android.systemui:NODOZE pickup"
          12-26 04:50:48.026 100 screenwake=1000:"android.policy:POWER"
          12-26 04:55:59.659 100 screenwake=u0a685:"com.android.systemui:PULSING_SINGLE_TAP"
          12-27 12:55:47.917 100 -cellular_high_tx_power screenwake=u0a743:"snapchat:screenwaker"
          12-27 13:00:00.000 100 screenwake=1000:"android.server.power:PLUGGED:true"
          12-28 14:09:00.431 100 screenwake=u0a743:"Braze v34.0.0 .com.braze.push.BrazeNotificationUtils"
          12-28 14:10:00.000 100 screenwake=1000:"android.server.wm:TURN_ON:handleTurnScreenOn"
    """.trimIndent()

    private val wakeups = """
        CPU wakeup stats:
          Recent waking activity:
            Subsystem Alarm:
              -56s21ms: 1000 [PER ], 
          Wakeup events:
            -4h15m26s629ms:
              Wakeup{mType=1, mElapsedMillis=3299622, mUptimeMillis=3291234, mIrqLines=[479], mResponsibleSubsystems=0x4}
              Attribution: Wifi []
            -4h15m36s442ms:
              Wakeup{mType=1, mElapsedMillis=3289809, mUptimeMillis=3285341, mIrqLines=[479], mResponsibleSubsystems=0x4}
              Attribution: Wifi [1000 PER , u0a885 FGS ], Alarm [u0a885 FGS ]
            -4h16m0s0ms:
              Wakeup{mType=2, mElapsedMillis=3289809, mUptimeMillis=3285341, mIrqLines=[479], mResponsibleSubsystems=0x4}
              Attribution: Wifi [u0a885 FGS ]
          Attribution stats:
            Subsystem Wifi: 30/77
    """.trimIndent()

    private val alarms = "9,1000,l,wua,*walarm*:IkeAlarmReceiver.ACTION_DPD,12\n9,10704,l,wua,*walarm*:Scan,3\n9,10704,l,wua,*walarm*:Other,5"

    private fun out(h: String, w: String, a: String) = "$h\n@@W\n$w\n@@A\n$a\n@@END"

    @Test fun everyScreenWakeHasAnOwner() {
        val r = WokeCore.parse(out(history, wakeups, alarms), now, utc)!!
        assertEquals(at(2026, 12, 26, 4, 29, 13, 124), r.since)
        assertEquals(listOf(By.ANDROID, By.APP, By.CHARGER, By.APP, By.TAP, By.POWER, By.PICKUP), r.screens.map { it.by })
        assertEquals(10743, r.screens[1].uid)
        assertEquals(at(2026, 12, 28, 14, 9, 0, 431), r.screens[1].time)
    }

    @Test fun sleepCountsOnlyRealWakeUps() {
        val r = WokeCore.parse(out(history, wakeups, alarms), now, utc)!!
        assertTrue(r.hasSleep)
        assertEquals(2, r.woken)
        assertEquals(mapOf(1000 to mapOf("Wifi" to 1), 10885 to mapOf("Wifi" to 1, "Alarm" to 1)), r.sleep)
        // The two count different times, so never both.
        assertTrue(r.alarms.isEmpty())
    }

    @Test fun olderAndroidGivesAlarmsInstead() {
        val r = WokeCore.parse(out("0 (10) RESET:TIME: 2023-01-01-00-00-00\n+1h02m screenwake=u10a5:\"mail\"", "Unknown option: --wakeups", alarms), now, utc)!!
        assertFalse(r.hasSleep)
        assertEquals(mapOf(1000 to 12, 10704 to 8), r.alarms)
        assertNull(r.since)
        assertEquals(1010005, r.screens.single().uid)
        assertNull(r.screens.single().time)
    }

    @Test fun decemberStaysInTheOldYear() {
        val line = "  12-31 23:59:00.000 80 screenwake=1000:\"android.policy:POWER\""
        assertEquals(at(2026, 12, 31, 23, 59), WokeCore.time(line, at(2027, 1, 1, 8, 0), utc))
        assertEquals(at(2026, 12, 31, 23, 59), WokeCore.time(line, at(2026, 12, 31, 23, 59, 30), utc))
    }

    @Test fun noAnswerIsNotNothingFound() {
        assertNull(WokeCore.parse("Error: no root", now, utc))
        assertNull(WokeCore.parse("@@W\n@@A\n@@END", now, utc))
        assertNull(WokeCore.uid("u0i12"))
    }

    // --- Leftover cleaner ---
    private val self = "com.sovereign.app"
    private val known = LeftoverCore.readKnown(File("src/main/assets/leftovers/folders.txt").readText())
    private val apps = (1..40).map { "com.app.n$it" }.toSet() + self + "android" + "org.telegram.messenger.web" + "com.Mixed.Case"
    private fun listing(dirs: List<String>, a: Set<String> = apps) = a.joinToString("\n") { "package:$it" } + "\n@@DIRS\n" + dirs.joinToString("\n") + "\n@@END"
    private fun find(dirs: List<String>, shell: Set<String> = apps, android: Set<String> = apps) = LeftoverCore.find(listing(dirs, shell), android, known, self)

    @Test fun onlyFoldersWithoutTheirAppAreFound() {
        val m = "/data/media/0"
        assertEquals(
            mapOf("$m/Android/data/com.gone.app" to "com.gone.app", "/storage/1A2B-3C4D/Android/media/com.gone.app" to "com.gone.app", "$m/viber" to "Viber"),
            find(listOf(
                "$m/Android/data/com.gone.app", "$m/Android/data/com.app.n3", "/storage/1A2B-3C4D/Android/media/com.gone.app", "/storage/1A2B-3C4D/Android/data/com.mixed.case",
                "$m/viber", "$m/Telegram", "$m/DCIM", "$m/Pictures", "$m/Android", "$m/com.my.folder", "$m/Android/data/notes", "/data/data/com.gone.app",
            )),
        )
    }

    @Test fun withoutARealAppListNothingIsFound() {
        val dirs = listOf("/data/media/0/Android/data/com.gone.app")
        assertNotNull(find(dirs))
        assertNull(find(dirs, shell = emptySet()))
        assertNull(find(dirs, android = emptySet()))
        assertNull(find(dirs, shell = apps - self))
        assertNull(find(dirs, android = setOf(self, "android")))
        assertNull(LeftoverCore.find("Error: exit 1", apps, known, self))
        // An app only one of the two lists has is still an app.
        assertEquals(emptyMap<String, String>(), find(dirs, android = apps + "com.gone.app"))
        assertEquals(emptyMap<String, String>(), find(dirs, shell = apps + "com.gone.app"))
    }

    @Test fun ownFoldersAreNeverTouched() {
        for (p in listOf(
            "/data/media/0", "/data/media/0/Android", "/data/media/0/Android/data", "/data/media/0/DCIM", "/data/media/0/Android/data/..", "/data/media/0/Android/data/a.b'; rm",
            "/data/data/com.a.b", "/storage/emulated/0/Android/data/com.a.b/files", "/data/media/0/../x/Android/data/com.a.b", "",
        )) assertFalse(p, LeftoverCore.mayDelete(p, known))
        assertTrue(LeftoverCore.mayDelete("/storage/emulated/0/Android/data/com.a.b", known))
    }

    @Test fun knownFoldersAreSafeToUse() {
        assertTrue(known.size >= 10)
        val phone = setOf("DCIM", "Pictures", "Movies", "Music", "Download", "Documents", "Android", "Alarms", "Ringtones", "Recordings", "Podcasts", "Audiobooks", "Notifications")
        for (k in known) {
            assertTrue(k.folder, Regex("[A-Za-z ]+").matches(k.folder) && k.folder !in phone && k.label.isNotEmpty() && k.packages.isNotEmpty())
            for (p in k.packages) assertTrue(p, Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)*(\\.\\*)?").matches(p) && '.' in p)
        }
    }

    private val dir = Files.createTempDirectory("left").toFile()
    @After fun clean() { dir.deleteRecursively() }
    private fun sh(c: String) = ProcessBuilder("sh", "-c", c).redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim()

    @Test fun theCommandsWorkInARealShell() {
        val media = File(dir, "media/0/Android/data").apply { mkdirs() }
        val gone = File(media, "com.gone.app/files").apply { mkdirs() }
        File(gone, "a.JPG").writeText("x"); File(gone, "cache.bin").writeBytes(ByteArray(50_000)); File(media, "com.app.n1").mkdirs()
        File(dir, "media/0/WhatsApp Business/Media").mkdirs(); File(dir, "sd/1A2B-3C4D/Android/obb/com.old.game").mkdirs()
        val keep = File(dir, "keep").apply { mkdirs() }; File(keep, "mine.txt").writeText("mine")
        Files.createSymbolicLink(File(media, "com.link.app").toPath(), keep.toPath())
        fun fake(s: String) = s.replace("/data/media", "$dir/media").replace("/storage/", "$dir/sd/")
        fun real(s: String) = s.replace("$dir/media", "/data/media").replace("$dir/sd/", "/storage/")

        val pm = "pm() { printf 'package:%s\\n' ${apps.joinToString(" ")}; }\n"
        val names = LeftoverCore.find(real(sh(pm + fake(LeftoverCore.LIST_COMMAND))), apps, known, self)!!
        assertEquals(setOf("/data/media/0/Android/data/com.gone.app", "/data/media/0/WhatsApp Business", "/storage/1A2B-3C4D/Android/obb/com.old.game"), names.keys)

        val items = LeftoverCore.sizes(real(sh(fake(LeftoverCore.sizeCommand(names.keys)))), names)
        assertEquals(3, items.size)
        items[0].let { assertEquals("com.gone.app", it.label); assertEquals(2, it.files); assertEquals(1, it.personal); assertTrue(it.bytes > 40_000) }

        for (p in names.keys) assertEquals("@@GONE", sh(fake(LeftoverCore.deleteCommand(p))))
        assertFalse(File(media, "com.gone.app").exists())
        assertTrue(File(media, "com.app.n1").exists())
        // A link is not followed, and stays.
        assertEquals("", sh(fake(LeftoverCore.deleteCommand("/data/media/0/Android/data/com.link.app"))))
        assertEquals("mine", File(keep, "mine.txt").readText())
    }
}

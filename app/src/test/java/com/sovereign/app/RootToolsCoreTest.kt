package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Tracker blocker, boot scripts, memory tuning and rescue backup. */
class RootToolsCoreTest {
    private fun sh(script: String, vararg args: String): Pair<Int, String> {
        val f = File.createTempFile("sov", ".sh")
        try {
            f.writeText(script)
            val p = ProcessBuilder(listOf("sh") + args + f.absolutePath).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            return p.waitFor() to out
        } finally {
            f.delete()
        }
    }

    private fun parses(script: String) {
        val (rc, out) = sh(script, "-n")
        assertEquals("$out\n$script", 0, rc)
    }

    @Test
    fun everyShellTextParses() {
        parses(ScriptsCore.RUN_ONE)
        parses(ScriptsCore.BOOT_SCRIPT)
        parses(ScriptsCore.saveCommand("a", "echo hi"))
        parses(ScriptsCore.enableCommand("a", true)); parses(ScriptsCore.enableCommand("a", false))
        parses(ScriptsCore.deleteCommand("a")); parses(ScriptsCore.runCommand("a")); parses(ScriptsCore.listCommand())
        parses(MemoryCore.BOOT_SCRIPT); parses(MemoryCore.statusCommand())
        for (z in MemoryCore.SIZES) for (s in MemoryCore.SWAPPINESS) parses(MemoryCore.saveCommand(MemoryCore.Config(z, s)))
        val id = PartsCore.Id("a.b", "a.b.C\$D")
        parses(PartsCore.blockCommand(listOf(id), mapOf(id to 0)))
        parses(PartsCore.unblockCommand(mapOf(id to 1), emptyMap()))
        parses(PartsCore.forgetCommand(mapOf(id to 11)))
        parses(RescueCore.listCommand())
        parses(RescueCore.copyCommand(RescueCore.Part("efs", "/dev/block/sda5", 10, true), "/data/a b/efs.img", 10123))
    }

    @Test
    fun bootWorkStopsAfterBadStarts() {
        for (s in listOf(ScriptsCore.BOOT_SCRIPT, MemoryCore.BOOT_SCRIPT)) {
            assertTrue(s.startsWith("#!/system/bin/sh\n"))
            val guard = s.indexOf("bootguard/tripped")
            assertTrue(guard > 0 && guard < s.indexOf("sys.boot_completed"))
            assertTrue(s.contains("-ge 2 ] && { touch \$D/paused; exit 0; }"))
        }
    }

    @Test
    fun scriptNamesAndText() {
        assertEquals("my_script", ScriptsCore.cleanName("my script!.sh"))
        assertEquals("evil", ScriptsCore.cleanName("../../evil.sh"))
        assertFalse(ScriptsCore.validName("a;b")); assertFalse(ScriptsCore.validName("")); assertFalse(ScriptsCore.validName(".run"))
        assertFalse(ScriptsCore.validName("-rf"))
        assertEquals("a\nb\n", ScriptsCore.cleanText("\uFEFFa\r\nb"))
        val l = ScriptsCore.parseList("@@S|one|1|1700000000|0\n@@S|two|0||\n@@S|b;d|1||\nnoise\n@@PAUSED\n")
        assertEquals(listOf(ScriptsCore.Script("one", true, 1700000000, 0), ScriptsCore.Script("two", false, null, null)), l.scripts)
        assertTrue(l.paused)
    }

    @Test
    fun memoryStatus() {
        val m = MemoryCore.parseStatus("@@DISK 3915501568\n@@SWAPS /dev/block/zram0 partition 3823728 3821156 -2\n@@SWP 60\n@@RAM 7647464\n@@CONF 75 100\n@@RESULT full\n")
        assertEquals(3915501568L, m.size); assertEquals(3821156L * 1024, m.used); assertEquals(60, m.swappiness)
        assertEquals(MemoryCore.Config(75, 100), m.config); assertEquals("full", m.result); assertTrue(m.waiting)
        assertFalse(m.copy(config = MemoryCore.Config(50, 0)).waiting)
        // This phone's own size is half its memory already, so half isn't offered as a change...
        assertEquals(listOf(0, 75, 100), m.choices)
        // ...unless it was chosen before; and the phone's own size survives a change.
        assertEquals(listOf(0, 50, 75, 100), m.copy(config = MemoryCore.Config(50, 0)).choices)
        assertEquals(100L, MemoryCore.parseStatus("@@DISK 900\n@@SWAPS /dev/block/zram0 partition 1 1 -2\n@@STOCK 100 60\n").stockSize)
        val none = MemoryCore.parseStatus("@@DISK 0\n@@SWAPS \n@@SWP 60\n@@RAM 100\n@@CONF \n@@RESULT \n")
        assertEquals(0L, none.size); assertTrue(none.config.stock)
        assertTrue(MemoryCore.saveCommand(MemoryCore.Config()).contains("rm -f ${MemoryCore.BOOT_PATH}"))
    }

    @Test
    fun trackers() {
        assertEquals("AppsFlyer", PartsCore.trackerOf("com.appsflyer.SingleInstallBroadcastReceiver", "org.shop"))
        assertEquals("Google Ads", PartsCore.trackerOf("com.google.android.gms.ads.MobileAdsInitProvider", "org.game"))
        // Needed for messages and for the app to start at all.
        for (c in listOf("com.google.firebase.messaging.FirebaseMessagingService", "com.google.firebase.provider.FirebaseInitProvider",
            "androidx.startup.InitializationProvider", "com.onesignal.FCMBroadcastReceiver", "org.shop.Boot")) assertNull(PartsCore.trackerOf(c, "org.shop"))
        // An app made by the kit's owner is not a tracker in itself.
        assertNull(PartsCore.trackerOf("com.mixpanel.mine.Sync", "com.mixpanel.mine"))
    }

    @Test
    fun partsRecord() {
        val r = mapOf(PartsCore.Id("a.b", "c.D\$E") to 1, PartsCore.Id("a.c", "a.c.R") to 0)
        assertEquals(r, PartsCore.parseRecord(PartsCore.serialize(r)))
        assertTrue(PartsCore.parseRecord("a.b/c;d 0\nx 0\na.b/c.D zz\n").isEmpty())
        val freed = r + (PartsCore.Id("a.d", "a.d.F") to 1 + PartsCore.FREED)
        assertEquals(freed, PartsCore.parseRecord(PartsCore.serialize(freed)))
        assertEquals(r, PartsCore.blocked(freed))
        val un = PartsCore.unblockCommand(r, emptyMap())
        assertTrue(un.contains("for c in 'a.b/c.D\$E'; do for u in \$U; do pm enable"))
        assertTrue(un.contains("for c in 'a.c/a.c.R'; do for u in \$U; do pm default-state"))
        val bl = PartsCore.blockCommand(r.keys, r)
        assertTrue(bl.indexOf("base64 -d") < bl.indexOf("pm disable"))
    }

    @Test
    fun rescueList() {
        val l = RescueCore.parseList("@@P|efs|/dev/block/sda5|67108864|1\n@@P|boot_b|/dev/block/sda20|67108864|0\n" +
            "@@P|x;y|/dev/block/a|1|1\n@@P|efs2|/data/x|5|1\n@@P|super|/dev/block/sda30|8589934592|0\n@@P|fsc|/dev/block/a||1\n")
        assertEquals(listOf("efs", "boot_b"), l.map { it.name })
        assertTrue(l[0].unique); assertFalse(l[1].unique)
        assertFalse(RescueCore.listCommand().contains(" of="))
        val c = RescueCore.copyCommand(l[0], "/data/x/efs.img", 10123)
        assertTrue(c.contains("dd if=/dev/block/sda5 of='/data/x/efs.img'"))
        assertNull(RescueCore.parseSha("@@SHA nope"))
    }

    @Test
    fun rescueVerify() {
        val data = ByteArray(700_000) { (it * 7).toByte() }
        val bytes = ByteArrayOutputStream()
        var sum = ""
        ZipOutputStream(bytes).use { z ->
            z.putNextEntry(ZipEntry("efs.img")); sum = RescueCore.pump(ByteArrayInputStream(data), z); z.closeEntry()
            z.putNextEntry(ZipEntry("README.txt")); z.write(1); z.closeEntry()
        }
        assertTrue(RescueCore.verify(ByteArrayInputStream(bytes.toByteArray()), mapOf("efs.img" to sum)))
        assertFalse(RescueCore.verify(ByteArrayInputStream(bytes.toByteArray()), mapOf("efs.img" to sum.reversed())))
        assertFalse(RescueCore.verify(ByteArrayInputStream(bytes.toByteArray()), mapOf("efs.img" to sum, "persist.img" to sum)))
    }
}

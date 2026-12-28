package com.sovereign.app

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phone as a USB stick, Who's Talking and the per-app settings. */
class StickTalkAppSettingsTest {

    // ---- USB stick ----

    private fun head(partition: Boolean = false, disc: Boolean = false, boots: Boolean = false, label: String = "") = ByteArray(StickCore.HEAD).also { b ->
        fun put(at: Int, s: String) = s.forEachIndexed { i, c -> b[at + i] = c.code.toByte() }
        if (partition) { b[450] = 0xEE.toByte(); b[510] = 0x55; b[511] = 0xAA.toByte() }
        if (disc) { put(0x8001, "CD001"); put(0x8028, label.padEnd(32)) }
        if (boots) put(0x8807, "EL TORITO SPECIFICATION")
    }

    @Test
    fun imagesAreToldApart() {
        assertEquals(StickCore.Kind.STICK, StickCore.kind(head(partition = true)))
        // Linux discs are made for both.
        assertEquals(StickCore.Kind.STICK, StickCore.kind(head(partition = true, disc = true, boots = true)))
        assertEquals(StickCore.Kind.DISC, StickCore.kind(head(disc = true, boots = true)))
        assertEquals(StickCore.Kind.FILES, StickCore.kind(head(disc = true)))
        assertNull(StickCore.kind(head()))
        assertNull(StickCore.kind("ANDROID!".toByteArray()))
        assertNull(StickCore.kind(ByteArray(0)))
        // The mark alone, without partitions, is only a boot sector.
        assertNull(StickCore.kind(head().also { it[510] = 0x55; it[511] = 0xAA.toByte() }))
        fun big(kind: StickCore.Kind, size: Long) = StickCore.Image("/a.iso", size, kind, "").tooBig
        assertTrue(big(StickCore.Kind.DISC, 5_000_000_000)); assertFalse(big(StickCore.Kind.STICK, 5_000_000_000))
        assertFalse(big(StickCore.Kind.DISC, 1151999L * 2048)); assertTrue(big(StickCore.Kind.FILES, 1152000L * 2048))
        assertEquals("MY DISC", StickCore.label(head(disc = true, label = "MY DISC")))
        assertEquals("", StickCore.label(head(partition = true)))
    }

    @Test
    fun imagesAreFoundWhateverTheirName() {
        val dir = createTempDir()
        try {
            val names = listOf("it's \"a\" \$(x) `y`.iso", "Übung  zwei.ISO")
            File(dir, "sub").mkdirs(); File(dir, "Android/data").mkdirs()
            fun make(f: File, h: ByteArray) = f.writeBytes(h + ByteArray(3_000_000))
            make(File(dir, names[0]), head(disc = true, boots = true, label = "WIN"))
            make(File(dir, "sub/${names[1]}"), head(partition = true))
            make(File(dir, "boot.img"), "ANDROID!".toByteArray().copyOf(StickCore.HEAD))
            make(File(dir, "Android/data/hidden.iso"), head(partition = true))
            File(dir, "small.iso").writeBytes(head(partition = true))
            val out = ProcessBuilder("sh", "-c", StickCore.LIST_COMMAND.replace(StickCore.STORAGE, dir.path)).start().inputStream.bufferedReader().readText()
            val list = StickCore.parseList(out)!!
            assertEquals(names.toSet(), list.map { it.name }.toSet())
            assertEquals(StickCore.Kind.DISC, list.first { it.name == names[0] }.kind)
            assertEquals(3_000_000L + StickCore.HEAD, list[0].size)
            assertNull(StickCore.parseList(out.substringBefore("@@end")))
            assertEquals(emptyList<StickCore.Image>(), StickCore.parseList("@@f 5 !! !!\n@@f x\n@@end"))
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun stickStatusIsRead() {
        assertNull(StickCore.parseStatus("@@off"))
        assertNull(StickCore.parseStatus(""))
        fun link(s: String) = StickCore.parseStatus(s)!!.link
        assertEquals(StickCore.Link.SEEN, link("@@on /a/b c.iso\n@@mode cd\n@@state configured\n"))
        assertEquals(StickCore.Link.WAITING, link("@@on /a\n@@state not attached"))
        assertEquals(StickCore.Link.EJECTED, link("@@on /a\n@@state configured\n@@ejected"))
        assertEquals("/a/b c.iso", StickCore.parseStatus("@@on /a/b c.iso")!!.path)
    }

    /** An ordinary folder in place of the kernel's: mkdir and rmdir do what the kernel would. */
    private class FakePhone(android: Boolean = true) {
        val dir: File = createTempDir()
        val gadget = File(dir, "gadget/g1")
        val function = File(gadget, "functions/mass_storage.sov")
        val link = File(gadget, "configs/b.1/mass_storage.sov")
        /** What Android itself has on the cable. */
        val debugging = File(gadget, "configs/b.1/f1")
        val image = File(dir, "it's a disc.iso").apply { writeText("x") }

        init {
            File(gadget, "functions/ffs.adb").mkdirs(); File(gadget, "configs/b.1").mkdirs()
            File(gadget, "UDC").writeText("port.0\n")
            File(dir, "udc/port.0").mkdirs(); File(dir, "udc/port.0/state").writeText("configured\n")
            if (android) java.nio.file.Files.createSymbolicLink(File(gadget, "configs/b.1/f1").toPath(), File(gadget, "functions/ffs.adb").toPath())
            tool("mkdir", "/bin/mkdir \"\$@\" || exit 1\ncase \"\$1\" in */mass_storage.sov) /bin/mkdir \"\$1/lun.0\";; esac")
            tool("rmdir", "case \"\$1\" in */mass_storage.sov) exec /bin/rm -r \"\$1\";; esac\nexec /bin/rmdir \"\$@\"")
            File(dir, "state").mkdirs()
            File("src/main/assets/usb/disk.sh").copyTo(File(dir, "state/run.sh"))
        }

        private fun tool(name: String, body: String) = File(dir, "bin/$name").apply { parentFile!!.mkdirs(); writeText("#!/bin/sh\n$body\n"); setExecutable(true) }

        fun run(args: String) = shell("sh $dir/state/run.sh $args")

        fun shell(command: String): String {
            val p = ProcessBuilder("sh", "-c", command).redirectErrorStream(true)
            p.environment().let {
                it["SOV_GADGET"] = "$dir/gadget"; it["SOV_UDC"] = "$dir/udc"; it["SOV_DIR"] = "$dir/state"
                it["PATH"] = "$dir/bin:" + it["PATH"]
            }
            val s = p.start()
            s.outputStream.close()
            val out = s.inputStream.bufferedReader().readText()
            assertTrue(s.waitFor(30, TimeUnit.SECONDS))
            return out.trim()
        }

        fun lun(name: String) = File(function, "lun.0/$name").readText().trim()
        fun udc() = File(gadget, "UDC").readText().trim()
        fun until(what: () -> Boolean): Boolean { repeat(80) { if (what()) return true; Thread.sleep(100) }; return false }
        fun close() { run("stop"); dir.deleteRecursively() }
    }

    @Test
    fun stickScriptPutsTheImageInAndTakesItOut() {
        val p = FakePhone()
        try {
            assertEquals("@@ok", p.run("probe"))
            assertFalse(p.function.exists())
            assertEquals("@@off", p.run("status"))
            assertEquals("@@badfile", p.run("start disk ${p.dir}/nothing.iso"))
            assertFalse(p.function.exists())
            assertEquals("@@ok", p.run(StickCore.startArgs(StickCore.Image(p.image.path, 1, StickCore.Kind.DISC, ""))))
            assertEquals("1", p.lun("ro")); assertEquals("1", p.lun("cdrom")); assertEquals("1", p.lun("removable"))
            assertEquals(p.image.path, p.lun("file"))
            assertTrue(p.link.exists())
            // Alone on the cable, or a PC's firmware does not see it.
            assertFalse(p.debugging.exists())
            assertEquals("port.0", p.udc())
            assertEquals(StickCore.Status(p.image.path, StickCore.Link.SEEN), StickCore.parseStatus(p.run("status")))
            // Another image takes its place, this time as a stick.
            assertEquals("@@ok", p.run("start disk ${StickCore.quote(p.image.path)}"))
            assertEquals("0", p.lun("cdrom"))
            // Android drops it when it rebuilds its gadget; it comes back.
            assertTrue(p.until { File(p.dir, "state/pid").exists() })
            p.link.delete()
            java.nio.file.Files.createSymbolicLink(p.debugging.toPath(), File(p.gadget, "functions/ffs.adb").toPath())
            assertTrue(p.until { p.link.exists() && !p.debugging.exists() })
            val watcher = File(p.dir, "state/pid").readText().trim()
            assertEquals("@@ok", p.run("stop"))
            assertFalse(p.function.exists()); assertFalse(p.link.exists())
            assertEquals(File(p.gadget, "functions/ffs.adb").canonicalPath, p.debugging.canonicalPath)
            assertTrue(java.nio.file.Files.isSymbolicLink(p.debugging.toPath()))
            assertEquals("port.0", p.udc())
            assertEquals("@@off", p.run("status"))
            assertTrue(p.until { !File("/proc/$watcher").exists() })
        } finally { p.close() }
    }

    @Test
    fun askingForTheStatusLeavesTheWatcherAlone() {
        val p = FakePhone()
        try {
            val script = File("src/main/assets/usb/disk.sh").readText()
            val start = StickCore.command(script, "start disk ${StickCore.quote(p.image.path)}").replace(StickCore.DIR, "${p.dir}/state")
            val status = StickCore.command(script, "status").replace(StickCore.DIR, "${p.dir}/state")
            repeat(5) {
                val out = p.shell("$start; $status; $status; $status")
                assertTrue(out, out.startsWith("@@ok") && out.contains("@@on "))
                assertTrue(p.until { File(p.dir, "state/pid").exists() })
                Thread.sleep(300)
                assertTrue(File("/proc/${File(p.dir, "state/pid").readText().trim()}").exists())
            }
            assertEquals(listOf("run.sh"), File(p.dir, "state").list()!!.filter { it.startsWith("run.") })
        } finally { p.close() }
    }

    @Test
    fun stickScriptLeavesTheKeyboardAndOddPhonesAlone() {
        val p = FakePhone()
        try {
            File(p.gadget, "functions/hid.sov").mkdirs()
            assertEquals("@@typing", p.run("start disk ${StickCore.quote(p.image.path)}"))
            assertFalse(p.function.exists())
            p.gadget.deleteRecursively()
            assertEquals("@@none", p.run("probe"))
        } finally { p.dir.deleteRecursively() }
    }

    // ---- Who's Talking ----

    private fun b(s: String) = java.net.InetAddress.getByName(s).address.toList()

    @Test
    fun connectionsAreRead() {
        val out = """
            @@tcp
              sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
               0: 0100007F:13AD 00000000:0000 0A 00000000:00000000 00:00000000 00000000  2000        0 1 1
               1: 0F02000A:A1B2 08080808:01BB 01 00000000:00000000 00:00000000 00000000 10123        0 1 1
               2: 0F02000A:A1B3 01010101:01BB 06 00000000:00000000 00:00000000 00000000 10124        0 1 1
               3: 0100007F:A1B3 0100007F:01BB 01 00000000:00000000 00:00000000 00000000 10125        0 1 1
               0: 0000000000000000FFFF00000F02000A:A1B4 0000000000000000FFFF000004040404:0050 02 00000000:00000000 00:00000000 00000000 10126        0 1 1
               1: 00000000000000000000000001000000:A1B4 B80D0120000000000000000001000000:01BB 01 00000000:00000000 00:00000000 00000000 1010127        0 1 1
            @@udp
               7: 0F02000A:A1B2 08080808:01BB 01 00000000:00000000 00:00000000 00000000 10123        0 1 1
               8: 00000000:0044 00000000:0000 07 00000000:00000000 00:00000000 00000000  1073        0 1 1
        """.trimIndent()
        assertEquals(setOf(
            TalkCore.Link(10123, false, b("8.8.8.8"), 443),
            TalkCore.Link(10126, false, b("4.4.4.4"), 80),
            TalkCore.Link(1010127, false, b("2001:db8::1"), 443),
            TalkCore.Link(10123, true, b("8.8.8.8"), 443),
        ), TalkCore.parse(out))
        // 64:ff9b::1.2.3.4
        assertEquals(b("1.2.3.4"), TalkCore.address("9BFF6400" + "00000000".repeat(2) + "04030201"))
        assertNull(TalkCore.address("xx000000")); assertNull(TalkCore.address("00"))
    }

    @Test
    fun appNumbersAndHomeAddresses() {
        assertEquals(10127, TalkCore.appId(1010127))
        assertEquals(10127, TalkCore.appId(20127))
        assertEquals(1000, TalkCore.appId(1000))
        for (a in listOf("10.0.0.1", "192.168.1.1", "172.31.0.1", "169.254.1.1", "224.0.0.251", "fe80::1", "fd00::1", "ff02::fb")) assertTrue(a, TalkCore.local(b(a)))
        for (a in listOf("8.8.8.8", "172.32.0.1", "192.169.0.1", "2606:4700::1111")) assertFalse(a, TalkCore.local(b(a)))
    }

    @Test
    fun ownersOfWellKnownAddresses() {
        val o = TalkCore.Owners(File("src/main/assets/net/owners.txt").readText())
        for ((a, name) in listOf(
            "8.8.8.8" to "Google", "2001:4860:4860::8888" to "Google", "1.1.1.1" to "Cloudflare", "2606:4700:4700::1111" to "Cloudflare",
            "9.9.9.9" to "Quad9", "2607:6bc0::10" to "Anthropic (Claude)", "157.240.1.35" to "Meta (Facebook)", "17.253.144.10" to "Apple", "149.154.167.50" to "Telegram", "151.101.1.140" to "Fastly",
        )) assertEquals(a, name, o.of(b(a)))
        assertEquals("", o.of(b("192.0.2.1")))
        val small = TalkCore.Owners("@Big\n10.0.0.0/8\n@Small\n10.1.0.0/17\n2001:db8::/33")
        assertEquals("Small", small.of(b("10.1.127.1"))); assertEquals("Big", small.of(b("10.1.128.1")))
        assertEquals("Small", small.of(b("2001:db8:7fff::1"))); assertEquals("", small.of(b("2001:db8:8000::1")))
    }

    @Test
    fun endedConnectionsStayListed() {
        val x = TalkCore.Link(1, false, b("8.8.8.8"), 443)
        val y = x.copy(port = 80)
        val first = TalkCore.merge(emptyMap(), setOf(x))
        val second = TalkCore.merge(first, setOf(y))
        assertEquals(mapOf(x to false, y to true), second)
        assertEquals(mapOf(x to true, y to false), TalkCore.merge(second, setOf(x)))
    }

    // ---- per-app settings ----

    private val game = AppSettingsCore.Rule(120, 80, AppSettingsCore.Rotation.LANDSCAPE)

    @Test
    fun appRulesAreKept() {
        val rules = mapOf("com.game" to game, "com.book" to AppSettingsCore.Rule(rotation = AppSettingsCore.Rotation.PORTRAIT))
        assertEquals(rules, AppSettingsCore.parse(AppSettingsCore.serialize(rules)))
        assertEquals(emptySet<String>(), AppSettingsCore.serialize(mapOf("com.a" to AppSettingsCore.Rule(), "a;reboot" to game)))
        assertEquals(emptyMap<String, AppSettingsCore.Rule>(), AppSettingsCore.parse(listOf("com.a - 0 -", "com.a x y Z", "com.a", "a;b 60 - -")))
    }

    @Test
    fun brightnessFollowsAndroidsSlider() {
        assertEquals(1, AppSettingsCore.light(1)); assertEquals(255, AppSettingsCore.light(100)); assertEquals(22, AppSettingsCore.light(50))
        assertTrue((2..100).all { AppSettingsCore.light(it) >= AppSettingsCore.light(it - 1) })
    }

    /** Runs the scripts with a `settings` that works on [table]. */
    private fun run(script: String, table: MutableMap<String, String>): String {
        val dir = createTempDir()
        try {
            table.forEach { (k, v) -> File(dir, k).writeText(v) }
            val fake = "settings() { case \$1 in get) cat $dir/\$3 2>/dev/null || echo null;; put) printf %s \"\$4\" > $dir/\$3;; delete) rm -f $dir/\$3;; esac; }\n"
            val out = ProcessBuilder("sh", "-c", fake + script).start().inputStream.bufferedReader().readText()
            table.clear(); dir.listFiles()!!.forEach { table[it.name] = it.readText() }
            return out
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun everythingComesBackAfterwards() {
        val mine = mapOf("peak_refresh_rate" to "Infinity", "screen_brightness" to "128", "screen_brightness_mode" to "1", "accelerometer_rotation" to "1", "user_rotation" to "0")
        val phone = mine.toMutableMap()
        val want = AppSettingsCore.values(game)
        assertEquals(mapOf("peak_refresh_rate" to DisplayCore.rateValue(120), "min_refresh_rate" to DisplayCore.rateValue(120), "screen_brightness_mode" to "0",
            "screen_brightness" to AppSettingsCore.light(80).toString(), "accelerometer_rotation" to "0", "user_rotation" to "1"), want)
        val before = AppSettingsCore.parseRead(run(AppSettingsCore.readScript(want.keys), phone), want.keys)!!
        assertEquals("null", before["min_refresh_rate"])
        assertTrue(run(AppSettingsCore.switchScript(before, want), phone).contains("@@OK"))
        assertEquals(want, phone)
        // On to an app that only wants the rate, then out.
        val rate = AppSettingsCore.values(AppSettingsCore.Rule(rate = 60))
        run(AppSettingsCore.switchScript(before, rate), phone)
        assertEquals(mine - "peak_refresh_rate" + rate, phone)
        run(AppSettingsCore.switchScript(before.filterKeys { it in rate }, emptyMap()), phone)
        assertEquals(mine, phone)
        assertNotEquals(want, phone)
    }

    @Test
    fun nothingIsChangedWithoutTheOldValues() {
        assertNull(AppSettingsCore.parseRead("a=1", listOf("a", "b")))
        assertNull(AppSettingsCore.parseRead("a=1\nb=", listOf("a", "b")))
        assertNull(AppSettingsCore.parseRead("a=1; reboot", listOf("a")))
    }

    @Test
    fun appInFront() {
        assertEquals("com.a.b", AppSettingsCore.parseTop("  topResumedActivity=ActivityRecord{1234 u0 com.a.b/.Main t12}"))
        assertEquals("com.a.b", AppSettingsCore.parseTop("    mResumedActivity: ActivityRecord{1234 u10 com.a.b/com.c.Main t12}"))
        assertNull(AppSettingsCore.parseTop(""))
    }
}

package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Font changer, app firewall, device info, module updates and scheduled-backup rotation. */
class NewToolsCoreTest {

    /** The generated shell must at least parse (sh -n), as it runs as root at boot. */
    private fun shParses(script: String) {
        val f = File.createTempFile("sov", ".sh")
        try {
            f.writeText(script)
            val p = ProcessBuilder("sh", "-n", f.absolutePath).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            assertEquals("sh -n: $out\n$script", 0, p.waitFor())
        } finally {
            f.delete()
        }
    }

    @Test
    fun fontBootScript() {
        val s = FontCore.PFD_SCRIPT
        assertTrue(s.startsWith("#!/system/bin/sh\n"))
        assertTrue(s.contains(FontCore.SCRIPT_TAG))
        assertTrue(s.contains("[ -f /data/adb/sovereign/bootguard/tripped ] && exit 0"))
        // Each slot in its own subshell, so a missing sans font doesn't skip the emoji bind.
        assertEquals(2, Regex("^\\($", RegexOption.MULTILINE).findAll(s).count())
        assertTrue(s.contains("F=${FontCore.path(FontCore.Slot.SANS)}\n"))
        assertTrue(s.contains("F=${FontCore.path(FontCore.Slot.EMOJI)}\n"))
        assertTrue(s.contains("/product/fonts/GoogleSans-Regular.ttf"))
        assertTrue(s.contains("/data/fonts/files/*/NotoColorEmoji.ttf"))
        shParses(s)
    }

    @Test
    fun fontCommands() {
        val i = FontCore.installCommand("/data/user/0/x/cache/fonts/picked.ttf", FontCore.Slot.EMOJI)
        assertTrue(i.contains("chcon u:object_r:system_file:s0 ${FontCore.path(FontCore.Slot.EMOJI)}"))
        assertTrue(i.trimEnd().endsWith("echo @@OK"))
        shParses(i)
        val r = FontCore.removeCommand(FontCore.Slot.SANS)
        assertTrue(r.contains("rm -f ${FontCore.path(FontCore.Slot.SANS)};"))
        assertTrue(r.contains("for f in ${FontCore.path(FontCore.Slot.EMOJI)};"))
        shParses(r)
        shParses(FontCore.statusCommand())
        val st = FontCore.parseStatus("sans\nlive-sans\n")
        assertTrue(st.sans); assertTrue(st.liveSans); assertFalse(st.emoji); assertFalse(st.liveEmoji)
    }

    @Test
    fun fontMagic() {
        assertTrue(FontCore.looksLikeFont(byteArrayOf(0, 1, 0, 0, 9)))
        assertTrue(FontCore.looksLikeFont("OTTO".toByteArray()))
        assertTrue(FontCore.looksLikeFont("true".toByteArray()))
        assertFalse(FontCore.looksLikeFont("ttcf".toByteArray()))
        assertFalse(FontCore.looksLikeFont("wOFF".toByteArray()))
        assertFalse(FontCore.looksLikeFont("PK\u0003\u0004".toByteArray()))
        assertFalse(FontCore.looksLikeFont(byteArrayOf(0, 1)))
    }

    @Test
    fun firewallRulesRoundTrip() {
        val rules = listOf(
            FirewallCore.Rule("com.example.app", wifi = true, data = false),
            FirewallCore.Rule("org.x.y", wifi = true, data = true),
            FirewallCore.Rule("com.none", wifi = false, data = false),
            FirewallCore.Rule("bad;rm -rf /", wifi = true, data = true),
        )
        val text = FirewallCore.serialize(rules)
        assertEquals("com.example.app 1 0\norg.x.y 1 1\n", text)
        val back = FirewallCore.parse(text + "garbage line here too\n\n")
        assertEquals(2, back.size)
        assertEquals(FirewallCore.Rule("org.x.y", true, true), back["org.x.y"])
        assertFalse(FirewallCore.validPackage("single"))
        assertFalse(FirewallCore.validPackage("a.b/../c"))
        assertTrue(FirewallCore.validPackage("com.android.chrome"))
    }

    @Test
    fun firewallScripts() {
        val a = FirewallCore.APPLY_SCRIPT
        assertTrue(a.contains("-I OUTPUT 1 -j ${FirewallCore.CHAIN}"))
        assertTrue(a.contains("! -o lo -m owner --uid-owner"))
        assertTrue(a.contains("-restore -w --noflush"))
        assertTrue(a.contains("wlan+"))
        assertTrue(a.contains("rmnet+"))
        // At boot, before the first unlock, /data/data is locked: the uid
        // must come from packages.list first (found on the phone, 2026-12-25).
        val list = a.indexOf("/data/system/packages.list")
        assertTrue(list >= 0)
        assertTrue(list < a.indexOf("stat -c %u"))
        shParses(a)
        val b = FirewallCore.BOOT_SCRIPT
        assertTrue(b.contains("iptables -w -S fw_OUTPUT"))
        shParses(b)
        val save = FirewallCore.saveCommand(listOf(FirewallCore.Rule("com.a.b", true, false)))
        assertTrue(save.contains(FirewallCore.BOOT_PATH))
        shParses(save)
        val rm = FirewallCore.removeAllCommand()
        assertTrue(rm.contains("-X ${FirewallCore.CHAIN}"))
        assertTrue(rm.trimEnd().endsWith("echo @@OK"))
        shParses(rm)
        assertTrue(FirewallCore.parseStatus("com.a.b 1 0\n@@LIVE 1\n@@BOOT\n@@STALE\n").stale)
        assertFalse(FirewallCore.parseStatus("com.a.b 1 0\n@@LIVE 1\n@@BOOT\n").stale)
        val others = FirewallCore.parseOtherApps(
            "package:/data/app/~~a==/com.work.app-b==/base.apk=com.work.app\nError: x\npackage:bad\n"
        )
        assertEquals(mapOf("com.work.app" to "/data/app/~~a==/com.work.app-b==/base.apk"), others)
        val st = FirewallCore.parseStatus("com.a.b 1 0\n@@LIVE 2\n@@BOOT\n")
        assertEquals(1, st.rules.size); assertEquals(2, st.liveRules); assertTrue(st.boot)
    }

    @Test
    fun deviceInfoValues() {
        assertTrue(DeviceInfoCore.validValue("Pixel 9 Pro"))
        assertTrue(DeviceInfoCore.validValue("SM-S928B"))
        assertFalse(DeviceInfoCore.validValue(""))
        assertFalse(DeviceInfoCore.validValue(" lead"))
        assertFalse(DeviceInfoCore.validValue("a'b"))
        assertFalse(DeviceInfoCore.validValue("a\nb"))
        assertFalse(DeviceInfoCore.validValue("x".repeat(41)))
        val keys = DeviceInfoCore.keys(DeviceInfoCore.Field.MODEL)
        assertTrue("ro.product.model" in keys)
        assertTrue("ro.product.vendor.model" in keys)
        assertFalse("ro.product.system.model" in keys)
        assertFalse(DeviceInfoCore.ALL_KEYS.any { it.contains("device") || it.contains("fingerprint") })
        val chosen = mapOf(DeviceInfoCore.Field.MODEL to "Pixel 9", DeviceInfoCore.Field.BRAND to "bad'value")
        assertEquals(mapOf(DeviceInfoCore.Field.MODEL to "Pixel 9"), DeviceInfoCore.parseValues(DeviceInfoCore.serialize(chosen)))
    }

    @Test
    fun deviceInfoScripts() {
        val chosen = mapOf(DeviceInfoCore.Field.MODEL to "Pixel 9 (test)")
        val b = DeviceInfoCore.bootScript(chosen)
        assertTrue(b.contains("[ -f /data/adb/sovereign/bootguard/tripped ] && exit 0"))
        assertTrue(b.contains("\$RP -n ro.product.model 'Pixel 9 (test)'"))
        assertFalse(b.contains("ro.product.brand"))
        shParses(b)
        val s = DeviceInfoCore.saveCommand(chosen)
        assertTrue(s.contains(DeviceInfoCore.ORIG))
        assertTrue(s.trimEnd().endsWith("echo @@OK"))
        shParses(s)
        shParses(DeviceInfoCore.resetCommand())
        shParses(DeviceInfoCore.readCommand())
        val props = DeviceInfoCore.parseProps("ro.product.model=Pixel 7\nro.product.odm.model=\n")
        assertEquals(mapOf("ro.product.model" to "Pixel 7"), props)
    }

    @Test
    fun moduleList() {
        val engine = "/data/adb/sovereign/modules"
        val out = """
            |@@MOD /data/adb/modules/zygisk_next
            |id=zygisksu
            |name=Zygisk Next
            |version=v1.2
            |versionCode=120
            |updateJson=https://example.org/zn.json
            |
            |@@MOD /data/adb/modules/plain
            |id=plain
            |name=No updates
            |versionCode=3
            |@@MOD /data/adb/modules/insecure
            |id=insecure
            |updateJson=http://example.org/x.json
            |@@MOD $engine/eng
            |id=eng
            |versionCode=1
            |updateJson=https://example.org/e.json
            |""".trimMargin()
        val list = ModuleUpdateCore.parseList(out, engine)
        assertEquals(listOf("zygisksu", "eng"), list.map { it.id })
        assertEquals("Zygisk Next", list[0].name)
        assertEquals(120L, list[0].versionCode)
        assertFalse(list[0].engine)
        assertTrue(list[1].engine)
        assertEquals("eng", list[1].name)
        shParses(ModuleUpdateCore.listCommand(engine))
    }

    @Test
    fun moduleUpdateJson() {
        val r = ModuleUpdateCore.parseUpdateJson(
            """{"version":"v1.3","versionCode":130,"zipUrl":"https://example.org/z.zip","changelog":"https://example.org/c.md"}""",
        )!!
        assertEquals(130L, r.versionCode)
        assertEquals("v1.3", r.version)
        assertEquals("https://example.org/c.md", r.changelog)
        val m = ModuleUpdateCore.Installed("a", "a", "v1.2", 120, "https://x.y/z.json", false)
        assertTrue(ModuleUpdateCore.isNewer(m, r))
        assertFalse(ModuleUpdateCore.isNewer(m.copy(versionCode = 130), r))
        assertNull(ModuleUpdateCore.parseUpdateJson("""{"versionCode":1,"zipUrl":"http://plain/z.zip"}"""))
        assertNull(ModuleUpdateCore.parseUpdateJson("""{"zipUrl":"https://e.org/z.zip"}"""))
        assertNull(ModuleUpdateCore.parseUpdateJson("not json"))
        val noLog = ModuleUpdateCore.parseUpdateJson("""{"versionCode":2,"zipUrl":"https://e.org/z.zip","changelog":""}""")!!
        assertNull(noLog.changelog)
        assertEquals("2", noLog.version)
    }

    @Test
    fun backupRotation() {
        assertEquals(
            "SovereignSnapshot-20261225-0300",
            ScheduleCore.snapshotName("Snapshot done: 41 app(s) with data, in SovereignSnapshot-20261225-0300."),
        )
        assertNull(ScheduleCore.snapshotName("Couldn't create the snapshot folder"))
        val made = listOf("SovereignSnapshot-20261203-0300", "SovereignSnapshot-20261201-0300", "SovereignSnapshot-20261202-0300")
        assertEquals(listOf("SovereignSnapshot-20261201-0300"), ScheduleCore.toDelete(made, 2))
        assertEquals(emptyList<String>(), ScheduleCore.toDelete(made, 3))
        assertEquals(made, ScheduleCore.decode(ScheduleCore.encode(made) + "\njunk\n"))
    }
}

package com.sovereign.app

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs the ready-made boot scripts themselves, on a made-up phone in a temporary folder. */
class BootDefaultsTest {
    private val assets = listOf(File("src/main/assets/boot"), File("app/src/main/assets/boot")).first { it.isDirectory }
    private val dir: File = Files.createTempDirectory("bootdefaults").toFile().also { it.deleteOnExit() }

    private fun file(name: String, text: String) = File(dir, name).also { it.parentFile!!.mkdirs(); it.writeText(text) }
    private fun read(name: String) = File(dir, name).readText().trim()

    private fun run(id: String, vararg args: String): Pair<Int, String> {
        val pb = ProcessBuilder(listOf("sh", File(assets, "$id.sh").absolutePath) + args).redirectErrorStream(true)
        pb.environment().apply {
            put("PATH", "$dir/bin:" + get("PATH"))
            put("SOV_DIR", dir.path); put("FAKE", dir.path)
            put("SOV_CHARGER", "$dir/charger"); put("SOV_SUPPLY", "$dir/supply")
            put("SOV_CPU", "$dir/cpu"); put("SOV_BLOCK", "$dir/block")
        }
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() to out
    }

    private fun tool(name: String, body: String) = file("bin/$name", "#!/bin/sh\n$body\n").setExecutable(true)

    private fun parses(command: String) {
        val p = ProcessBuilder("sh", "-n", "-c", command).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals("$out\n$command", 0, p.waitFor())
    }

    @Test
    fun everyCommandIsValidShell() {
        parses(ScriptsCore.BOOT_SCRIPT)
        parses(ScriptsCore.masterCommand(true)); parses(ScriptsCore.masterCommand(false))
        parses(DefaultsCore.extraCommand()); parses(DefaultsCore.sumsCommand())
        parses(DefaultsCore.forgetCommand("a.b.c"))
        for (id in DefaultsCore.ALL) {
            val text = File(assets, "$id.sh").readText()
            parses(text)
            parses(DefaultsCore.installCommand(id, text, "x\n")); parses(DefaultsCore.onCommand(id, text, "x\n")); parses(DefaultsCore.offCommand(id))
            // The app hands a script over as one argument.
            assertTrue(DefaultsCore.onCommand(id, text, "x\n").length < 30_000)
        }
        parses(DefaultsCore.chargeCommand("echo", 80)); parses(DefaultsCore.chargeCommand("echo", 100))
    }

    @Test
    fun masterSwitchComesBeforeAnythingRuns() {
        val s = ScriptsCore.BOOT_SCRIPT
        assertTrue(s.indexOf("[ -f ${ScriptsCore.OFF} ] && exit 0") in 1 until s.indexOf("sov-logs.sh early"))
        assertTrue(s.indexOf(ScriptsCore.OFF) < s.indexOf("for f in"))
    }

    @Test
    fun chargeLimit() {
        file("charger/charge_stop_level", "100"); file("charger/charge_start_level", "0")
        assertEquals(1, run("sov-charge").first)
        file("sov-charge.conf", "80\n")
        val (rc, out) = run("sov-charge")
        assertEquals(out, 0, rc)
        assertEquals("80", read("charger/charge_stop_level")); assertEquals("75", read("charger/charge_start_level"))
        assertEquals(0, run("sov-charge", "100").first)
        assertEquals("100", read("charger/charge_stop_level")); assertEquals("0", read("charger/charge_start_level"))
        for (bad in listOf("20", "101", "8;id")) assertEquals(1, run("sov-charge", bad).first)
        assertEquals("100", read("charger/charge_stop_level"))
    }

    @Test
    fun chargeLimitElsewhereAndNowhere() {
        assertEquals(2, run("sov-charge", "80").first)
        file("supply/BAT/charge_control_end_threshold", "100")
        assertEquals(0, run("sov-charge", "85").first)
        assertEquals("85", read("supply/BAT/charge_control_end_threshold"))
    }

    @Test
    fun performanceProfileAndBack() {
        for (p in 0..1) {
            file("cpu/policy$p/scaling_governor", "sched_pixel\n")
            file("cpu/policy$p/scaling_available_governors", "sched_pixel powersave performance\n")
        }
        file("block/sda/queue/scheduler", "[mq-deadline] kyber none\n")
        file("sov-perf.conf", DefaultsCore.perfConf("performance", null))
        val (rc, out) = run("sov-perf")
        assertEquals(out, 0, rc)
        assertEquals("performance", read("cpu/policy1/scaling_governor"))
        assertEquals("[mq-deadline] kyber none", read("block/sda/queue/scheduler"))
        assertEquals(0, run("sov-perf", "off").first)
        assertEquals("sched_pixel", read("cpu/policy0/scaling_governor"))
        file("sov-perf.conf", "gov nothere\n")
        assertEquals(1, run("sov-perf").first)
        assertEquals("sched_pixel", read("cpu/policy0/scaling_governor"))
    }

    /** A phone with a file per setting; "wm" knows the display size. */
    private fun settingsPhone() {
        tool("settings", "f=\"\$FAKE/set/\$2:\$3\"; mkdir -p \"\$FAKE/set\"; case \$1 in get) cat \"\$f\" 2>/dev/null || echo null ;; put) echo \"\$4\" > \"\$f\" ;; esac")
        tool("wm", "f=\"\$FAKE/wm_\$1\"; if [ -n \"\$2\" ]; then echo \"\$2\" > \"\$f\"; else echo \"Physical \$1: 420\"; [ -s \"\$f\" ] && echo \"Override \$1: \$(cat \"\$f\")\"; true; fi")
    }

    @Test
    fun settingsKeeperPutsBackOnlyWhatWasReset() {
        settingsPhone()
        file("set/global:window_animation_scale", "0.5"); file("set/system:peak_refresh_rate", "90.0")
        file("set/global:private_dns_mode", "hostname"); file("set/global:private_dns_specifier", "dns.example.org"); file("wm_density", "380")
        assertEquals(0, run("sov-settings", "save").first)
        // An update resets everything; the speed was changed on purpose afterwards.
        for (f in listOf("set/system:peak_refresh_rate", "wm_density", "set/global:private_dns_specifier")) File(dir, f).delete()
        file("set/global:private_dns_mode", "opportunistic"); file("set/global:window_animation_scale", "0.25")
        val (rc, out) = run("sov-settings")
        assertEquals(out, 0, rc)
        assertEquals("90.0", read("set/system:peak_refresh_rate")); assertEquals("380", read("wm_density"))
        assertEquals("hostname", read("set/global:private_dns_mode")); assertEquals("dns.example.org", read("set/global:private_dns_specifier"))
        assertEquals("0.25", read("set/global:window_animation_scale"))
        assertTrue(read("sov-settings.conf").contains("window_animation_scale 0.25"))
    }

    @Test
    fun settingsKeeperLeavesOthersAlone() {
        settingsPhone()
        assertEquals(0, run("sov-settings", "save").first)
        val (rc, out) = run("sov-settings")
        assertEquals(0, rc); assertTrue(out, out.contains("Nothing to keep"))
        // Picked at another resolution: putting it back would make everything tiny.
        file("wm_density", "280"); file("wm_size", "720x1600")
        run("sov-settings", "save")
        File(dir, "wm_density").delete(); File(dir, "wm_size").delete()
        assertTrue(run("sov-settings").second.contains("left alone"))
        assertFalse(File(dir, "wm_density").exists())
        // Back to the phone's own on purpose, then saved: forgotten.
        run("sov-settings", "save")
        assertEquals("", read("sov-settings.conf"))
    }

    @Test
    fun appFreezer() {
        tool("pm", "case \"\$1 \$3\" in 'list --user') printf 'package:a.on\\npackage:a.off\\npackage:com.android.systemui\\n' ;; 'list -d') echo package:a.off ;; 'disable-user 0') echo \"\$4\" >> \"\$FAKE/frozen\"; echo \"Package \$4 new state: disabled-user\" ;; esac")
        tool("sleep", ":")
        file("sov-apps.conf", "a.on\na.off\na.gone\ncom.android.systemui\nbad;name\n")
        val (rc, out) = run("sov-apps")
        assertEquals(out, 0, rc)
        assertEquals("a.on", read("frozen"))
        assertTrue(out.contains("a.off: still off")); assertTrue(out.contains("a.gone: not installed"))
    }

    @Test
    fun undoSwitchesBackOnAndRemembersWhatFailed() {
        // Like Android's own: refuses anything but an empty input.
        tool("pm", "case \"\$1 \$4\" in 'path '*) ;; 'enable a.good') [ -z \"\$(cat)\" ] && echo \"Package \$4 new state: enabled\" ;; esac")
        file("sov-apps.did", "a.good\na.stuck\n")
        assertEquals(0, run("sov-apps", "undo").first)
        assertEquals("a.stuck", read("sov-apps.did"))
    }

    @Test
    fun readingWhatThePhoneOffers() {
        val b64 = java.util.Base64.getEncoder().encodeToString("gov performance\n".toByteArray())
        val x = DefaultsCore.parseExtra("@@C|sov-perf|$b64\n@@C|evil|$b64\n@@CHG|100\n@@GOV|sched_pixel userspace performance \n@@IO|[mq-deadline] kyber none\n")
        assertEquals("performance", x.governor); assertNull(x.scheduler); assertEquals(100, x.charge)
        assertEquals(listOf("sched_pixel", "performance"), x.governors)
        assertEquals(listOf("mq-deadline", "kyber", "none"), x.schedulers)
        assertNull(DefaultsCore.parseExtra("@@GOV|\n").charge)

        val l = ScriptsCore.parseList("@@S|mine|1||\n@@S|sov-logs|1|5|0\n@@OFF\n")
        assertEquals(listOf("mine"), l.scripts.map { it.name }); assertEquals(listOf("sov-logs"), l.defaults.map { it.name })
        assertFalse(l.master); assertTrue(ScriptsCore.parseList("").master)
    }
}

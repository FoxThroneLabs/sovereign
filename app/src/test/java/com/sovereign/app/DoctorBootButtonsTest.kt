package com.sovereign.app

import com.sovereign.app.DoctorCore.Check
import com.sovereign.app.DoctorCore.Fix
import java.io.File
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DoctorBootButtonsTest {
    private val magisk = DoctorCore.Facts(true, EngineBootGuard.Engine.MAGISK, zygiskSet = true)
    private fun checks(f: DoctorCore.Facts) = DoctorCore.diagnose(f).map { it.check }
    private fun sysui(version: Int? = PowerMenuIntegration.BUNDLED_VERSION, waiting: Boolean = false, tripped: Boolean = false) =
        PowerMenuIntegration.Status(true, true, version, waiting, false, tripped, false)

    // ---- Root Doctor ----

    private val healthy = "@@SE|Enforcing\n@@ENV|1\n@@ENG|m||\n@@ZY|libzygisk.so\n@@FREE|8048868\n" +
        "@@MOD|sovereign_powermenu|zc|Sovereign System UI\n@@MOD|other|d|Other | with a bar\n@@END\n"

    @Test fun doctor_healthyPhone() {
        val f = DoctorCore.parse(healthy, magisk.copy(sysui = sysui()))!!
        assertEquals(listOf("sovereign_powermenu", "other"), f.modules.map { it.id })
        assertEquals("Other | with a bar", f.modules[1].name)
        assertEquals(7860L, f.freeMb)
        val d = DoctorCore.diagnose(f)
        assertTrue(d.none { it.level >= DoctorCore.Level.WARN })
        assertEquals(setOf(Check.ROOT, Check.ZYGISK, Check.SYSUI, Check.MODULES, Check.MODULES_OFF), d.map { it.check }.toSet())
    }

    @Test fun doctor_neverJudgesHalfAnAnswer() = assertNull(DoctorCore.parse(healthy.removeSuffix("@@END\n"), magisk))

    @Test fun doctor_noRootSaysWhy() {
        assertEquals(listOf(Check.NO_ROOT), checks(DoctorCore.Facts(false)))
        assertEquals(listOf(Check.ROOT_LOST_UPDATE), checks(DoctorCore.Facts(false, updatedSinceRoot = true)))
    }

    @Test fun doctor_findsWhatIsWrong() {
        val f = DoctorCore.parse(
            "@@SE|Permissive\n@@ENG|m|k|\n@@ZY|0\n@@FREE|409600\n@@MOD|bad|b|\n@@MOD|hook|z|Hook\n@@MOD|new|u|New\n@@END",
            magisk.copy(zygiskSet = false, suForApps = false, scriptsPaused = true, scriptsOn = 1, scriptsFailed = listOf("mine"), notifications = false, sysui = sysui(tripped = true)))!!
        val d = DoctorCore.diagnose(f).associateBy { it.check }
        assertEquals(Fix.MAGISK_FILES, d[Check.MAGISK_FILES]!!.fix)
        assertFalse(Check.SU_HIDDEN in d)   // the missing files are the reason: said once
        assertEquals(Fix.ZYGISK, d[Check.ZYGISK_NEEDED]!!.fix)
        assertEquals(listOf("Hook"), d[Check.ZYGISK_NEEDED]!!.args)
        assertEquals(listOf("bad"), d[Check.MODULE_BROKEN]!!.args)
        assertEquals(listOf("Hook"), d[Check.MODULE_WRONG_CPU]!!.args)
        assertEquals(listOf("New"), d[Check.MODULES_RESTART]!!.args)
        assertEquals(listOf("400"), d[Check.STORAGE]!!.args)
        for (c in listOf(Check.TWO_ENGINES, Check.SELINUX, Check.SCRIPTS_PAUSED, Check.SCRIPT_FAILED, Check.NOTIFICATIONS, Check.SYSUI_TRIPPED)) assertTrue("$c", c in d)
        assertFalse(Check.SCRIPTS in d)
        assertFalse(Check.MODULES in d)
        assertEquals(DoctorCore.Level.BAD, DoctorCore.diagnose(f).first().level)
    }

    @Test fun doctor_zygiskNeedsARestartOrNothing() {
        assertTrue(Check.ZYGISK_RESTART in checks(magisk))
        // Off and nobody needs it: not a problem, so not a word.
        assertTrue(checks(magisk.copy(zygiskSet = false)).none { it.name.startsWith("ZYGISK") })
    }

    @Test fun doctor_guardSpeaksOnceForAllModules() {
        val f = DoctorCore.parse(healthy, magisk.copy(guardTripped = true, sysui = sysui(tripped = true)))!!
        val c = checks(f)
        assertEquals(Check.GUARD, c.first())
        assertFalse(Check.MODULES_OFF in c || Check.SYSUI_TRIPPED in c)
    }

    @Test fun doctor_sysuiStates() {
        val f = magisk.copy(zygiskRuns = true)
        assertTrue(Check.SYSUI_MISSING in checks(f.copy(sysui = sysui(null))))
        assertTrue(Check.SYSUI_OLD in checks(f.copy(sysui = sysui(1))))
        assertTrue(Check.SYSUI_RESTART in checks(f.copy(sysui = sysui(waiting = true))))
    }

    @Test fun doctor_onlyReads() {
        val c = DoctorCore.command("arm64-v8a")
        for (bad in listOf("rm ", "touch", "mkdir", "> /", "chmod", "setenforce")) assertFalse(bad, bad in c)
    }

    // ---- Slow Boot Finder ----

    private val zone = TimeZone.getTimeZone("UTC")
    private fun file(id: String, up: String, cpu: String = "u 0: 3325058 8410877\nu 10069: 1200000 300000\nu 10077: 19869 17389", boot: String = "24000") = "@@FILE|$id.txt\n" +
        "@@AT|1798754200|$up\n@@P|ro.boottime.init|1020000000\n@@P|ro.boottime.zygote|9707000000\n@@P|ro.boottime.bootanim|\n" +
        "@@BOOTSTAT\nboottime.bootloader.total\t6500\nboot_complete\t$boot\n" +
        "@@EVENTS\n12-31 21:55:25.272   880   880 I boot_progress_ams_ready: 15637\n" +
        "@@MAGISK\n12-31 21:55:21.529   615   617 I : * Running module post-fs-data scripts\n" +
        "12-31 21:55:21.600   615   617 I : quick: exec [post-fs-data.sh]\n12-31 21:55:21.650   615   617 I : slow one: exec [post-fs-data.sh]\n" +
        "12-31 21:55:25.150   615   617 I : * Loading modules\n12-31 21:55:26.000   615   617 I : late: exec [service.sh]\n12-31 21:55:40.000   615   617 I : ** boot-complete triggered\n" +
        "@@CPU\n$cpu\n@@END\n"

    @Test fun slow_readsAStart() {
        val h = SlowBootCore.parse(file("a", "85.10") + "@@NOW|a\n", zone)
        val s = h.current!!
        assertEquals(30500L, s.total)
        assertEquals(listOf(SlowBootCore.Part.BOOTLOADER to 6500L, SlowBootCore.Part.KERNEL to 1020L, SlowBootCore.Part.SYSTEM to 8687L,
            SlowBootCore.Part.ANDROID to 5930L, SlowBootCore.Part.LAST to 8363L), s.parts)
        assertEquals(s.total, s.parts.sumOf { it.second })
        // Scripts of the service stage run beside the start and hold nothing up.
        assertEquals(listOf("slow one" to 2957L, "quick" to 50L), s.modules)
        assertEquals(1500L, s.cpu[10069])
        assertNull(SlowBootCore.usual(h))
    }

    @Test fun slow_theLastModuleEndsWhenAndroidStarts() {
        // Up for 85.1 s at 21:56:40, zygote at 9.707 s: 21:55:24.607, so not until the next line at 25.150.
        val s = SlowBootCore.parse(file("a", "85.10") + "@@NOW|a\n", zone).current!!
        assertEquals(1798754200L * 1000 - 85100, s.time)
        assertEquals(s.time + 9707 - at("21:55:21.650"), s.modules.first { it.first == "slow one" }.second)
    }

    private fun at(t: String) = java.time.LocalDateTime.parse("2026-12-31T$t").toInstant(java.time.ZoneOffset.UTC).toEpochMilli()

    @Test fun slow_oldSecondsPsAndLateFiles() {
        val s = SlowBootCore.parse(file("a", "85.10", "p 10069   1:02.17\np 10069   0:01.00\np  UID     TIME+", "24") + "@@NOW|a\n", zone).current!!
        assertEquals(30500L, s.total)
        assertEquals(63170L, s.cpu[10069])
        // Hours later the processor time says nothing about the start.
        assertTrue(SlowBootCore.parse(file("a", "9000.00") + "@@NOW|a\n", zone).current!!.cpu.isEmpty())
    }

    @Test fun slow_usualIsTheMiddleOfTheOthers() {
        val all = file("a", "80", boot = "60000") + file("b", "80", boot = "20000") + file("c", "80", boot = "21000") + file("d", "80", boot = "90000")
        assertEquals(27500L, SlowBootCore.usual(SlowBootCore.parse("$all@@NOW|a\n", zone)))
    }

    @Test fun slow_measuringAndCutOffFiles() {
        val h = SlowBootCore.parse(file("b", "80").removeSuffix("@@END\n") + "@@NOW|a\n@@LOCK|${SlowBootCore.DIR}/a.lock\n", zone)
        assertTrue(h.measuring)
        assertTrue(h.starts.isEmpty())
    }

    // ---- Button Remapper ----

    @Test fun buttons_settingsSurvive() {
        val s = ButtonsCore.Setup(mapOf(ButtonsCore.Press.UP_LONG to "app:com.example.app", ButtonsCore.Press.DOWN_DOUBLE to "script:my_script"), screenOff = false)
        val back = ButtonsCore.parseConf(ButtonsCore.conf(s))
        for (p in ButtonsCore.Press.entries) assertEquals(s.job(p), back.job(p))
        assertFalse(back.screenOff)
        assertEquals("none", ButtonsCore.parseConf("up_long app:a;reboot\n").job(ButtonsCore.Press.UP_LONG))
    }

    @Test(expected = IllegalArgumentException::class)
    fun buttons_refusesOtherCommands() { ButtonsCore.conf(ButtonsCore.Setup(mapOf(ButtonsCore.Press.UP_LONG to "script:x; reboot"))) }

    @Test fun buttons_theListenerKnowsEveryJob() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "module/buttons").isDirectory }
        val java = File(root, "module/buttons/java/com/sovereign/buttons/Buttons.java").readText()
        for (j in ButtonsCore.JOBS - "none" + listOf("app", "script")) assertTrue(j, "case \"$j\":" in java)
        assertTrue("\"screen_off\"" in java)
        assertTrue(File(root, "app/src/main/assets/buttons/buttons.dex").length() > 0)
    }

    @Test fun buttons_status() {
        val s = ButtonsCore.parse("@@ON|1\n@@RUNS|1\n@@STATE|ok noquiet\n@@C|up_long torch\n@@END")
        assertTrue(s.on && s.runs && !s.quiet && !s.paused)
        assertEquals("torch", s.setup!!.job(ButtonsCore.Press.UP_LONG))
        assertNull(ButtonsCore.parse("@@STATE|\n@@END").setup)
        assertFalse(s.noButtons)
        assertTrue(ButtonsCore.parse("@@ON|1\n@@STATE|nobuttons\n@@END").noButtons)
    }

    // ---- Sovereign Island's extras ----

    @Test fun island_partsAreTheModules() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "module/powermenu-zygisk").isDirectory }
        val java = File(root, "module/powermenu-zygisk/java/com/sovereign/powermenu/FoxIsland.java").readText()
        assertTrue("KEY_WITHOUT = \"${SovereignIsland.KEY_WITHOUT}\"" in java)
        assertTrue("!w.contains(\"${SovereignIsland.MUSIC}\"), !w.contains(\"${SovereignIsland.PROGRESS}\")" in java)
        assertEquals(setOf("music"), SovereignIsland.parts("music,nonsense"))
        assertTrue(SovereignIsland.parts(null).isEmpty())
    }
}

package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostsCoreTest {

    @Test
    fun bootScript() {
        val s = HostsCore.PFD_SCRIPT
        assertTrue(s.startsWith("#!/system/bin/sh\n"))
        assertTrue(s.contains(HostsCore.SCRIPT_TAG))
        assertTrue(s.contains("[ -f /data/adb/sovereign/bootguard/tripped ] && exit 0"))
        assertTrue(s.contains("F=${HostsCore.FILE}\n"))
        assertTrue(s.contains("for t in ${HostsCore.TARGET}; do"))
        assertTrue(s.trimEnd().endsWith("exit 0"))
    }

    @Test
    fun commandsKeepRomEntriesAndEndWithOk() {
        val en = HostsCore.enableCommand()
        assertTrue(en.contains("cat ${HostsCore.TARGET} > ${HostsCore.ORIG}"))
        assertTrue(en.contains("[ -f ${HostsCore.FILE} ] || cat ${HostsCore.ORIG} > ${HostsCore.FILE}"))
        assertTrue(en.contains("chcon u:object_r:system_file:s0 ${HostsCore.FILE}"))
        assertTrue(en.trimEnd().endsWith("echo @@OK"))
        val w = HostsCore.writeAdsCommand("/data/x'y")
        assertTrue(w.contains("{ cat ${HostsCore.ORIG}; echo; echo '${HostsCore.AD_MARK}'; cat '/data/x'\\''y'; echo; sed -n "))
        assertTrue(w.contains("cat ${HostsCore.DIR}/hosts.new > ${HostsCore.FILE}"))  // in place: live bind sees it
        assertTrue(HostsCore.clearAdsCommand().contains("{ cat ${HostsCore.ORIG}; echo; sed -n "))
        assertTrue(HostsCore.disableCommand().contains("rm -rf ${HostsCore.DIR};"))
    }

    @Test
    fun parseStatus() {
        val s = HostsCore.parseStatus("on\nlive\nblocked 81234\n")
        assertTrue(s.on); assertTrue(s.live); assertFalse(s.module); assertEquals(81234, s.blocked)
        val m = HostsCore.parseStatus("module\n")
        assertTrue(m.module); assertFalse(m.on); assertEquals(0, m.blocked)
    }

    @Test
    fun sharedBindMatchesBootAnimation() {
        assertTrue(BootAnimCore.PFD_SCRIPT.contains(SovBind.body(BootAnimCore.FILE, BootAnimCore.TARGETS)))
    }
}

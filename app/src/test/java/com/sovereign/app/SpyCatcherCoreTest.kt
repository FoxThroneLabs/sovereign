package com.sovereign.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpyCatcherCoreTest {

    @Test
    fun listKeepsOnlyPlainDomains() {
        val sites = SpyCatcherCore.parseList("# Title\n\nFake-Shop.example\nfake-shop.example\ngithub.com\n1.2.3.4\nevil.top; rm -rf /\n'x'.com\nwww.trap.shop\n")
        assertEquals(listOf("fake-shop.example", "www.trap.shop"), sites)
        assertEquals("0.0.0.0 fake-shop.example\n0.0.0.0 www.fake-shop.example\n0.0.0.0 www.trap.shop\n", SpyCatcherCore.hostsLines(sites))
        assertFalse(SpyCatcherCore.usable(sites))
        assertTrue(SpyCatcherCore.usable(List(9000) { "s$it.example" }))
    }

    @Test
    fun dnsSettingIsReadAndPutBackExactly() {
        assertEquals(SpyCatcherCore.Dns.OURS, SpyCatcherCore.dnsOf(DnsCore.Setting("hostname", "DNS.quad9.net")))
        assertEquals(SpyCatcherCore.Dns.OWN, SpyCatcherCore.dnsOf(DnsCore.Setting("hostname", "dns.adguard-dns.com")))
        assertEquals(SpyCatcherCore.Dns.OFF, SpyCatcherCore.dnsOf(DnsCore.Setting("opportunistic", "dns.quad9.net")))
        assertEquals(SpyCatcherCore.Dns.OFF, SpyCatcherCore.dnsOf(DnsCore.Setting(null, null)))
        assertEquals("settings put global private_dns_specifier dns.google && settings put global private_dns_mode hostname",
            DnsCore.command(DnsCore.Setting("hostname", "dns.google")))
        assertEquals("settings put global private_dns_mode off && settings delete global private_dns_specifier", DnsCore.command(DnsCore.OFF))
        // Damaged values never reach the shell.
        assertEquals("settings delete global private_dns_mode && settings delete global private_dns_specifier",
            DnsCore.command(DnsCore.Setting("hostname", "a.b; reboot")))
    }

    @Test
    fun typedAddress() {
        assertEquals("dns.example.com", DnsCore.cleanHost(" https://DNS.example.com/dns-query "))
        assertEquals("abc123.dns.nextdns.io", DnsCore.cleanHost("abc123.dns.nextdns.io"))
        for (bad in listOf("", "8.8.8.8", "localhost", "a b.com", "dns.example.com;id", "2001:db8::1")) assertNull(bad, DnsCore.cleanHost(bad))
    }

    /** The real shell commands, on real files: each list changes without disturbing the other. */
    @Test
    fun listsShareTheHostsFile() {
        val dir = kotlin.io.path.createTempDirectory("hosts").toFile()
        fun sh(cmd: String): String {
            val p = ProcessBuilder("sh", "-c", cmd.replace(HostsCore.DIR, dir.path)).redirectErrorStream(true).start()
            return p.inputStream.bufferedReader().readText().also { p.waitFor() }
        }
        val hosts = File(dir, "hosts")
        val rom = "127.0.0.1 localhost\n10.0.0.1 rom.entry"   // no newline at the end
        File(dir, "hosts.orig").writeText(rom); hosts.writeText(rom)
        val ads = File(dir, "ads").apply { writeText("0.0.0.0 ad.one\n0.0.0.0 ad.two\n") }
        val scam = File(dir, "scam").apply { writeText("0.0.0.0 bad.shop\n0.0.0.0 www.bad.shop\n") }
        fun counts() = HostsCore.parseStatus(sh(HostsCore.statusCommand())).let { it.blocked to it.scam }

        assertTrue(sh(HostsCore.writeScamCommand(scam.path)).trim().endsWith("@@OK"))
        assertEquals(0 to 1, counts())
        assertTrue(hosts.readText().startsWith("$rom\n"))
        assertTrue(sh(HostsCore.writeAdsCommand(ads.path)).trim().endsWith("@@OK"))
        assertEquals(2 to 1, counts())
        repeat(3) { sh(HostsCore.writeScamCommand(scam.path)) }   // daily renewals don't pile up
        assertEquals(2 to 1, counts())
        assertEquals(1, hosts.readLines().count { it == HostsCore.SCAM_MARK })
        sh(HostsCore.clearScamCommand())
        assertEquals(2 to 0, counts())
        sh(HostsCore.writeScamCommand(scam.path))
        sh(HostsCore.clearAdsCommand())
        assertEquals(0 to 1, counts())
        sh(HostsCore.clearScamCommand())
        assertEquals(rom, hosts.readText().trim())

        // Only Spy Catcher's list: nothing of the user's would be lost by removing the file.
        fun untouched() = HostsCore.parseStatus(sh(HostsCore.statusCommand())).untouched
        sh(HostsCore.writeScamCommand(scam.path))
        assertTrue(untouched())
        // AdAway writes its list in another style; it must be noticed and survive.
        val adAway = "# made by AdAway\n127.0.0.1 localhost\n127.0.0.1 ad.three\n"
        hosts.writeText(adAway)
        sh(HostsCore.writeScamCommand(scam.path))
        assertEquals(0 to 1, counts())
        assertFalse(untouched())
        sh(HostsCore.clearScamCommand())
        assertEquals(adAway.trim(), hosts.readText().trim())
        dir.deleteRecursively()
    }
}

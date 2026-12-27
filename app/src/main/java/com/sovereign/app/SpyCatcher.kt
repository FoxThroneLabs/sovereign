package com.sovereign.app

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Spy Catcher: blocks scam, phishing and malware sites in every app, in two layers.
 *
 *  1. Safe DNS: Android's own Private DNS pointed at Quad9, which refuses known
 *     malware and phishing sites. Needs only the shell (root or Foxlink).
 *  2. Scam list: HaGeZi's "Fake" list (fake shops, rip-offs, subscription traps) in
 *     Sovereign's systemless hosts file, next to Ad Block's list. Needs root.
 *
 * Each layer is read back from the phone, never assumed: the card says "on" only
 * for what is really in place. This object is the pure part, unit tested.
 */
object SpyCatcherCore {
    const val DNS_HOST = "dns.quad9.net"
    const val LIST_URL = "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/fake-onlydomains.txt"

    /** Quad9's own "is it working" site: always refused by Quad9, real everywhere else. */
    const val DNS_TEST_SITE = "isitblocked.org"
    const val NORMAL_SITE = "example.com"

    /** Outside this range the download is damaged or not the list, and is not used. */
    const val MIN_SITES = 1_000
    const val MAX_SITES = 60_000

    private val DOMAIN = Regex("^(?=.{4,253}$)([a-z0-9_]([a-z0-9_-]{0,61}[a-z0-9_])?\\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]$")

    /** Never blocked, whatever a list says: updates, the list itself and the DNS test depend on them. */
    private val NEVER = setOf(
        "github.com", "githubusercontent.com", "raw.githubusercontent.com", "google.com", "android.com",
        "quad9.net", "dns.quad9.net", "example.com", "workers.dev", "discord.com",
    )

    /** Domains in the list text: one per line, comments and anything that isn't a plain domain dropped. */
    fun parseList(text: String): List<String> =
        text.lineSequence().map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && it[0] != '#' && DOMAIN.matches(it) && it !in NEVER }
            .distinct().toList()

    fun usable(sites: List<String>) = sites.size in MIN_SITES..MAX_SITES

    /** Hosts lines. A hosts file has no wildcards, so each site is listed with and without "www.". */
    fun hostsLines(sites: List<String>): String = buildString(sites.size * 60) {
        for (s in sites) {
            append("0.0.0.0 ").append(s).append('\n')
            if (!s.startsWith("www.")) append("0.0.0.0 www.").append(s).append('\n')
        }
    }

    enum class Dns { OURS, OWN, OFF, UNSUPPORTED }

    fun dnsOf(s: DnsCore.Setting): Dns = when (s.provider) {
        null -> Dns.OFF
        DNS_HOST -> Dns.OURS
        else -> Dns.OWN
    }
}

object SpyCatcher {
    private const val PREFS = "sovereign_spy_catcher"
    private const val WORK = "sovereign_spy_catcher"
    private const val MAX_BYTES = 4 * 1024 * 1024

    enum class Power { ROOT, SHELL, NONE }

    data class State(
        val power: Power,
        val dns: SpyCatcherCore.Dns,
        val dnsHost: String?,
        val scamSites: Int,
        val hostsPossible: Boolean,
    ) {
        val active get() = dns == SpyCatcherCore.Dns.OURS || scamSites > 0
    }

    enum class Turn { ON, OWN_DNS_LEFT, NETWORK_REFUSED, FAILED }

    enum class Test { WORKING, NOT_BLOCKED, OFFLINE }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun dns(c: Context) =
        if (PrivateDns.supported) SpyCatcherCore.dnsOf(PrivateDns.read(c)) else SpyCatcherCore.Dns.UNSUPPORTED

    suspend fun state(c: Context): State = withContext(Dispatchers.IO) {
        val uid = RootShell.execute("id -u").trim()
        val power = when (uid) { "0" -> Power.ROOT; "2000" -> Power.SHELL; else -> Power.NONE }
        val hosts = if (power == Power.ROOT) SystemlessHosts.state() else null
        val possible = hosts != null && (hosts.status.on ||
            (hosts.lane == SystemlessHosts.Lane.READY && !hosts.status.module))
        State(power, dns(c), PrivateDns.read(c).provider, hosts?.status?.let { if (it.on) it.scam else 0 } ?: 0, possible)
    }

    /**
     * Turn on every layer this phone can take. The user's own private DNS is left
     * alone unless [replaceOwnDns]. Safe DNS is only kept when the network works with it.
     */
    suspend fun enable(c: Context, replaceOwnDns: Boolean = false): Turn = withContext(Dispatchers.IO) {
        val s = state(c)
        if (s.power == Power.NONE) return@withContext Turn.FAILED
        // The list is fetched first, while DNS is still the one known to work here.
        val listOk = s.hostsPossible && (s.scamSites > 0 || refreshList(c, start = true))
        var refused = false
        val wantDns = s.dns == SpyCatcherCore.Dns.OFF || (s.dns == SpyCatcherCore.Dns.OWN && replaceOwnDns)
        var dnsOk = s.dns == SpyCatcherCore.Dns.OURS
        if (wantDns) {
            val before = PrivateDns.read(c)
            prefs(c).edit().putString("prev_mode", before.mode).putString("prev_host", before.host).apply()
            val change = PrivateDns.set(c, DnsCore.Setting("hostname", SpyCatcherCore.DNS_HOST))
            dnsOk = change == PrivateDns.Change.DONE
            refused = change == PrivateDns.Change.NETWORK_REFUSED
        }
        if (listOk) schedule(c)
        when {
            refused -> Turn.NETWORK_REFUSED
            s.dns == SpyCatcherCore.Dns.OWN && !replaceOwnDns -> Turn.OWN_DNS_LEFT
            dnsOk || listOk -> Turn.ON
            else -> Turn.FAILED
        }
    }

    /** Everything Spy Catcher put in place goes; a DNS setting that isn't ours is never touched. */
    suspend fun disable(c: Context): Boolean = withContext(Dispatchers.IO) {
        WorkManager.getInstance(c).cancelUniqueWork(WORK)
        val p = prefs(c)
        if (dns(c) == SpyCatcherCore.Dns.OURS) {
            val prev = DnsCore.Setting(p.getString("prev_mode", null), p.getString("prev_host", null))
            val back = if (prev.provider == SpyCatcherCore.DNS_HOST || prev.mode == null) DnsCore.AUTOMATIC else prev
            // The earlier provider may not work on this network; Android's default always does.
            if (PrivateDns.set(c, back) != PrivateDns.Change.DONE) PrivateDns.set(c, DnsCore.AUTOMATIC)
        }
        val hosts = SystemlessHosts.state().status
        if (hosts.on && hosts.scam > 0) {
            // The hosts file itself goes too when nothing but Spy Catcher ever wrote to it.
            if (p.getBoolean("started_hosts", false) && hosts.untouched) SystemlessHosts.disable()
            else SystemlessHosts.clearScam()
        }
        p.edit().clear().apply()
        !state(c).active
    }

    /** Download the list and put it in place. With [start], turns systemless hosts on when it is off. */
    suspend fun refreshList(c: Context, start: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            val sites = SpyCatcherCore.parseList(fetch(SpyCatcherCore.LIST_URL))
            if (!SpyCatcherCore.usable(sites)) return@withContext false
            if (!SystemlessHosts.state().status.on) {
                if (!start || !SystemlessHosts.enable()) return@withContext false
                prefs(c).edit().putBoolean("started_hosts", true).apply()
            }
            val tmp = File.createTempFile("scam", ".hosts", c.cacheDir)
            try {
                tmp.writeText(SpyCatcherCore.hostsLines(sites))
                SystemlessHosts.writeScam(tmp.absolutePath).also { ok ->
                    if (ok) prefs(c).edit().putString("sample", sites[sites.size / 2]).apply()
                }
            } finally {
                tmp.delete()
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun fetch(url: String): String {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 15000
        con.readTimeout = 20000
        con.setRequestProperty("User-Agent", "Sovereign")
        try {
            if (con.responseCode != 200) throw java.io.IOException("http ${con.responseCode}")
            val out = java.io.ByteArrayOutputStream()
            con.inputStream.use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES) throw java.io.IOException("too large")
                }
            }
            return out.toString("UTF-8")
        } finally {
            con.disconnect()
        }
    }

    /** Asked fresh where Android allows it; before Android 10 a remembered answer can linger a few minutes. */
    private suspend fun dnsTestSiteOpen(): Boolean =
        if (Build.VERSION.SDK_INT >= 29) PrivateDns.leadsSomewhere(SpyCatcherCore.DNS_TEST_SITE)
        else PrivateDns.resolves(SpyCatcherCore.DNS_TEST_SITE)

    /** A real try: a normal site must load, and a site each active layer blocks must not. */
    suspend fun test(c: Context): Test = withContext(Dispatchers.IO) {
        if (!PrivateDns.leadsSomewhere(SpyCatcherCore.NORMAL_SITE)) return@withContext Test.OFFLINE
        val s = state(c)
        val sample = prefs(c).getString("sample", null)
        val dnsOk = s.dns != SpyCatcherCore.Dns.OURS || !dnsTestSiteOpen()
        val listOk = s.scamSites == 0 || sample == null || !PrivateDns.resolves(sample)
        if (s.active && dnsOk && listOk) Test.WORKING else Test.NOT_BLOCKED
    }

    /** New scam sites appear daily, so the list is renewed once a day while it is on. */
    fun schedule(c: Context) {
        val req = PeriodicWorkRequestBuilder<SpyCatcherWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

class SpyCatcherWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Only renews a list that is there: turning it off elsewhere stays off.
        if (SystemlessHosts.state().status.scam > 0) SpyCatcher.refreshList(applicationContext, start = false)
        return Result.success()
    }
}

/** What to tell the user after switching it on. */
internal fun spyTurnMessage(t: SpyCatcher.Turn): Int = when (t) {
    SpyCatcher.Turn.ON -> R.string.spy_turned_on
    SpyCatcher.Turn.OWN_DNS_LEFT -> R.string.spy_own_dns_left
    SpyCatcher.Turn.NETWORK_REFUSED -> R.string.spy_network_refused
    SpyCatcher.Turn.FAILED -> R.string.spy_failed
}

/** Tools tab: Spy Catcher's switch, what each layer is really doing, and a test. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SpyCatcherCard(state: SpyCatcher.State?, onChanged: (SpyCatcher.State) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var busy by remember { mutableStateOf(false) }
    var testLine by remember { mutableStateOf<SpyCatcher.Test?>(null) }

    fun toast(res: Int) = Toast.makeText(context, context.getString(res), Toast.LENGTH_LONG).show()

    fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        testLine = null
        scope.launch {
            try {
                block()
                onChanged(SpyCatcher.state(context))
            } finally {
                busy = false
            }
        }
    }

    InfoCard(tr(R.string.lbl_spy_catcher)) {
        Text(tr(R.string.spy_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val s = state
        if (s == null) {
            Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
        } else {
            val ours = s.dns == SpyCatcherCore.Dns.OURS
            StatusRow(tr(R.string.spy_layer_dns), when (s.dns) {
                SpyCatcherCore.Dns.OURS -> tr(R.string.spy_on)
                SpyCatcherCore.Dns.OWN -> tr(R.string.spy_dns_yours)
                else -> tr(R.string.tw_off)
            }, ours)
            StatusRow(tr(R.string.spy_layer_list), when {
                s.scamSites > 0 -> tr(R.string.spy_sites, s.scamSites)
                s.power != SpyCatcher.Power.ROOT -> tr(R.string.spy_needs_root)
                else -> tr(R.string.tw_off)
            }, s.scamSites > 0)
            Spacer(modifier = Modifier.height(4.dp))
            if (s.dns == SpyCatcherCore.Dns.OWN) {
                Text(tr(R.string.spy_own_dns_note, s.dnsHost.orEmpty()), color = theme.mutedText, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
            }
            Text(tr(R.string.spy_privacy), color = theme.mutedText, fontSize = 12.sp)
            Spacer(modifier = Modifier.height(4.dp))
            Text(tr(R.string.spy_limits), color = theme.mutedText, fontSize = 12.sp)
            if (s.power == SpyCatcher.Power.NONE && !ours) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(tr(R.string.spy_by_hand), color = theme.bodyText, fontSize = 13.sp)
            }
            testLine?.let {
                Spacer(modifier = Modifier.height(6.dp))
                Text(tr(when (it) {
                    SpyCatcher.Test.WORKING -> R.string.spy_test_ok
                    SpyCatcher.Test.NOT_BLOCKED -> R.string.spy_test_bad
                    SpyCatcher.Test.OFFLINE -> R.string.spy_test_offline
                }), color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(8.dp))

            @Composable
            fun Action(label: Int, main: Boolean = false, onClick: () -> Unit) {
                val fg = if (main) theme.buttonText else theme.bodyText
                Button(
                    onClick = onClick,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = if (main) theme.accent else theme.cardFill, contentColor = fg),
                ) { Text(tr(label), color = fg, fontWeight = if (main) FontWeight.Bold else FontWeight.Normal) }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.power == SpyCatcher.Power.NONE) {
                    if (!ours) Action(R.string.spy_copy, main = true) {
                        PrivateDns.copy(context, SpyCatcherCore.DNS_HOST)
                        toast(R.string.spy_copied)
                    }
                    Action(R.string.spy_open_settings) {
                        PrivateDns.openSettings(context)
                    }
                } else {
                    val canAdd = s.dns == SpyCatcherCore.Dns.OFF || (s.hostsPossible && s.scamSites == 0)
                    if (canAdd) Action(R.string.sh_turn_on, main = true) { work { toast(spyTurnMessage(SpyCatcher.enable(context))) } }
                    if (s.dns == SpyCatcherCore.Dns.OWN) Action(R.string.spy_use_quad9) {
                        work { toast(spyTurnMessage(SpyCatcher.enable(context, replaceOwnDns = true))) }
                    }
                    if (s.active) Action(R.string.sh_turn_off) {
                        work { toast(if (SpyCatcher.disable(context)) R.string.spy_turned_off else R.string.spy_failed) }
                    }
                }
                if (s.active) Action(R.string.spy_test) {
                    if (!busy) {
                        busy = true
                        scope.launch { try { testLine = SpyCatcher.test(context) } finally { busy = false } }
                    }
                }
            }
        }
        if (busy) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        }
    }
}

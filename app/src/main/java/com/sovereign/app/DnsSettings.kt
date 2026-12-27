package com.sovereign.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import kotlin.coroutines.resume

/**
 * Android's own Private DNS setting (encrypted DNS for every app), changed through
 * the shell: root or Foxlink. Used by the DNS card in Settings and by Spy Catcher.
 * Pure part, unit tested.
 */
object DnsCore {
    /** Android's modes: off, "opportunistic" (automatic) and "hostname" (one chosen provider). */
    data class Setting(val mode: String?, val host: String?) {
        /** The chosen provider, or null when Android picks (automatic) or it is off. */
        val provider: String? get() = host?.trim()?.lowercase()?.takeIf { mode == "hostname" && it.isNotEmpty() }
    }

    val AUTOMATIC = Setting("opportunistic", null)
    val OFF = Setting("off", null)

    /** A ready-made choice: brand name, address, and what it does. */
    data class Provider(val name: String, val host: String, val about: Int)

    val PROVIDERS get() = listOf(
        Provider("Quad9", "dns.quad9.net", R.string.dns_about_quad9),
        Provider("Cloudflare", "one.one.one.one", R.string.dns_about_fast),
        Provider("Cloudflare Security", "security.cloudflare-dns.com", R.string.dns_about_malware),
        Provider("Cloudflare Family", "family.cloudflare-dns.com", R.string.dns_about_family),
        Provider("AdGuard", "dns.adguard-dns.com", R.string.dns_about_ads),
        Provider("Google", "dns.google", R.string.dns_about_fast),
    )

    private val HOST = Regex("^(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]([a-z0-9-]{0,61}[a-z0-9])?$")

    /** What the user typed, as a plain host name, or null. Android takes a name here, not an IP address. */
    fun cleanHost(typed: String): String? {
        val h = typed.trim().lowercase()
            .removePrefix("https://").removePrefix("tls://").substringBefore('/').removeSuffix(".")
        return h.takeIf { HOST.matches(it) }
    }

    private val MODES = setOf("off", "opportunistic", "hostname")

    /** Shell line that sets [s]. Damaged or unknown values mean Android's default. */
    fun command(s: Setting): String {
        val h = s.host?.let { cleanHost(it) }
        val m = s.mode?.takeIf { it in MODES && (it != "hostname" || h != null) }
        val setMode = if (m == null) "settings delete global private_dns_mode" else "settings put global private_dns_mode $m"
        val setHost = if (h == null) "settings delete global private_dns_specifier" else "settings put global private_dns_specifier $h"
        // The provider must be there before "hostname" starts, and stay until it ends.
        return if (m == "hostname") "$setHost && $setMode" else "$setMode && $setHost"
    }
}

object PrivateDns {
    enum class Change { DONE, NETWORK_REFUSED, FAILED }

    val supported get() = Build.VERSION.SDK_INT >= 28

    private fun global(c: Context, key: String): String? =
        try { Settings.Global.getString(c.contentResolver, key)?.takeUnless { it == "null" } } catch (e: Exception) { null }

    fun read(c: Context) = DnsCore.Setting(global(c, "private_dns_mode"), global(c, "private_dns_specifier"))

    /** True when a shell that may change it (root or Foxlink) answers. */
    suspend fun canChange(): Boolean = RootShell.execute("id -u").trim().let { it == "0" || it == "2000" }

    /** True when [host] leads somewhere real (0.0.0.0 is a common way to say "blocked"). */
    fun resolves(host: String): Boolean = try {
        InetAddress.getAllByName(host).any { !it.isAnyLocalAddress && !it.isLoopbackAddress }
    } catch (e: Exception) {
        false
    }

    /**
     * Asks the phone's DNS right now, skipping everything it remembers. Remembered
     * answers keep working for minutes after DNS breaks, so they prove nothing.
     * Null when no DNS server answered; an empty list when it said "no such site".
     */
    suspend fun askNow(host: String): List<InetAddress>? {
        if (Build.VERSION.SDK_INT < 29) {
            // No way to skip the memory here: a name never asked before does the same.
            return withContext(Dispatchers.IO) {
                try { InetAddress.getAllByName("s${System.nanoTime()}.github.io").toList() } catch (e: Exception) { null }
            }
        }
        return withTimeoutOrNull(4000) {
            suspendCancellableCoroutine { cont ->
                val cancel = CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                DnsResolver.getInstance().query(null, host, DnsResolver.FLAG_NO_CACHE_LOOKUP, { it.run() }, cancel,
                    object : DnsResolver.Callback<List<InetAddress>> {
                        override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                            // 0 = found, 3 = no such site; anything else is a server that failed.
                            if (cont.isActive) cont.resume(if (rcode == 0 || rcode == 3) answer else null)
                        }

                        override fun onError(error: DnsResolver.DnsException) {
                            if (cont.isActive) cont.resume(null)
                        }
                    })
            }
        }
    }

    /** True when DNS leads [host] somewhere real, asked fresh. */
    suspend fun leadsSomewhere(host: String): Boolean =
        askNow(host).orEmpty().any { !it.isAnyLocalAddress && !it.isLoopbackAddress }

    private fun networkUses(c: Context, host: String): Boolean = try {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val lp = cm.getLinkProperties(cm.activeNetwork)
        Build.VERSION.SDK_INT >= 28 && lp?.isPrivateDnsActive == true && lp.privateDnsServerName.equals(host, true)
    } catch (e: Exception) {
        false
    }

    /**
     * Change the setting. A chosen provider is only kept when names can be looked up
     * through it: some networks (work, school, hotel) refuse it, which would leave the
     * phone offline, so then the setting from before comes straight back. Offline there
     * is nothing to try it on, and it is kept for the next network.
     *
     * The try runs to its end even when the user leaves the screen meanwhile, and what to
     * go back to is saved first, so [finishInterrupted] can do it if the app was killed.
     */
    suspend fun set(c: Context, to: DnsCore.Setting): Change = withContext(Dispatchers.IO + NonCancellable) {
        val before = read(c)
        val online = askNow("example.com") != null
        RootShell.execute(DnsCore.command(to))
        val now = read(c)
        if (now.provider != to.provider || (to.provider == null && now.mode != to.mode)) return@withContext Change.FAILED
        val host = to.provider ?: return@withContext Change.DONE
        if (!online) return@withContext Change.DONE
        trial(c).edit().putBoolean("on", true).putString("host", host)
            .putString("before_mode", before.mode).putString("before_host", before.host).commit()
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < deadline) {
            delay(1000)
            if (networkUses(c, host) && leadsSomewhere("example.com")) {
                trial(c).edit().clear().commit()
                return@withContext Change.DONE
            }
        }
        RootShell.execute(DnsCore.command(before))
        trial(c).edit().clear().commit()
        Change.NETWORK_REFUSED
    }

    private fun trial(c: Context) = c.getSharedPreferences("sovereign_dns_trial", Context.MODE_PRIVATE)

    /** At app start: a try that was cut off is finished, unless the provider turned out to work. */
    suspend fun finishInterrupted(c: Context) = withContext(Dispatchers.IO) {
        val t = trial(c)
        if (!t.getBoolean("on", false)) return@withContext
        if (read(c).provider == t.getString("host", null) && askNow("example.com") == null) {
            RootShell.execute(DnsCore.command(DnsCore.Setting(t.getString("before_mode", null), t.getString("before_host", null))))
        }
        t.edit().clear().commit()
        Unit
    }

    fun copy(c: Context, host: String) =
        (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Private DNS", host))

    fun openSettings(c: Context) {
        try { c.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) } catch (e: Exception) { }
    }
}

/** Settings tab: choose the DNS every app uses. */
@Composable
fun DnsCard() {
    if (!PrivateDns.supported) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var current by remember { mutableStateOf(PrivateDns.read(context)) }
    var canChange by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var typedWrong by remember { mutableStateOf(false) }

    val providers = DnsCore.PROVIDERS
    val own = current.provider?.takeIf { p -> providers.none { it.host == p } }
    var custom by remember { mutableStateOf(own != null) }

    LaunchedEffect(Unit) {
        own?.let { typed = it }
        canChange = PrivateDns.canChange()
    }

    fun toast(res: Int) = Toast.makeText(context, context.getString(res), Toast.LENGTH_LONG).show()

    fun pick(to: DnsCore.Setting) {
        if (busy) return
        if (canChange != true) {
            // No shell to change it with: hand over the address to paste in Android's settings.
            to.provider?.let { PrivateDns.copy(context, it); toast(R.string.spy_copied) }
            return
        }
        busy = true
        scope.launch {
            try {
                toast(when (PrivateDns.set(context, to)) {
                    PrivateDns.Change.DONE -> R.string.dns_changed
                    PrivateDns.Change.NETWORK_REFUSED -> R.string.spy_network_refused
                    PrivateDns.Change.FAILED -> R.string.spy_failed
                })
                current = PrivateDns.read(context)
                custom = current.provider?.let { p -> providers.none { it.host == p } } == true
            } finally {
                busy = false
            }
        }
    }

    @Composable
    fun Choice(name: String, about: String, selected: Boolean, onPick: () -> Unit) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(enabled = !busy, onClick = onPick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected, onClick = onPick, enabled = !busy,
                colors = RadioButtonDefaults.colors(selectedColor = theme.accent, unselectedColor = theme.mutedText),
            )
            Column(modifier = Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(name, color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(about, color = theme.mutedText, fontSize = 12.sp)
            }
        }
    }

    InfoCard(tr(R.string.dns_title)) {
        Text(tr(R.string.dns_desc), color = theme.mutedText, fontSize = 13.sp)
        if (canChange == false) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(tr(R.string.dns_by_hand), color = theme.bodyText, fontSize = 13.sp)
        }
        Spacer(modifier = Modifier.height(6.dp))
        val chosen = current.provider
        Choice(tr(R.string.sov2_automatic), tr(R.string.dns_about_auto), chosen == null && current.mode != "off" && !custom) {
            pick(DnsCore.AUTOMATIC)
        }
        providers.forEach { p ->
            Choice(p.name, tr(p.about), chosen == p.host && !custom) { pick(DnsCore.Setting("hostname", p.host)) }
        }
        Choice(tr(R.string.dns_own), own ?: tr(R.string.dns_about_own), custom) { custom = true }
        if (custom) {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it; typedWrong = false },
                singleLine = true,
                isError = typedWrong,
                placeholder = { Text("dns.example.com", color = theme.mutedText) },
                supportingText = if (typedWrong) ({ Text(tr(R.string.dns_wrong_address)) }) else null,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = theme.bodyText, unfocusedTextColor = theme.bodyText,
                    focusedBorderColor = theme.accent, unfocusedBorderColor = theme.mutedText, cursorColor = theme.accent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = {
                    val h = DnsCore.cleanHost(typed)
                    if (h == null) typedWrong = true else pick(DnsCore.Setting("hostname", h))
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
            ) { Text(tr(R.string.dns_use_this), color = theme.buttonText, fontWeight = FontWeight.Bold) }
        }
        Choice(tr(R.string.tw_off), tr(R.string.dns_about_off), chosen == null && current.mode == "off" && !custom) {
            pick(DnsCore.OFF)
        }
        if (canChange == false) {
            Button(
                onClick = { PrivateDns.openSettings(context) },
                colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
            ) { Text(tr(R.string.spy_open_settings), color = theme.buttonText, fontWeight = FontWeight.Bold) }
        }
        if (busy) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(tr(R.string.dns_trying), color = theme.mutedText, fontSize = 12.sp)
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        }
    }
}

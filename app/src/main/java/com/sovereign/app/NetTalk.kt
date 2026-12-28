package com.sovereign.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress

/**
 * Who's Talking (root): which apps are connected to the internet right now, and to whom.
 * It reads the kernel's own list of connections; nothing is captured or sent, and there
 * is no VPN. The owner of an address comes from a list inside the app.
 */
object TalkCore {
    /** [address] is 4 or 16 bytes, always the far end. */
    data class Link(val uid: Int, val udp: Boolean, val address: List<Byte>, val port: Int)

    /** One line on standard input is answered with one reading, so a single root process serves the whole screen. */
    const val COMMAND = "while read -r x; do echo @@tcp; cat /proc/net/tcp /proc/net/tcp6 2>/dev/null; echo @@udp; cat /proc/net/udp /proc/net/udp6 2>/dev/null; echo @@end; done"

    /** The kernel prints addresses as 32-bit words in the processor's own (little-endian) order. */
    fun address(hex: String): List<Byte>? {
        if (hex.length != 8 && hex.length != 32) return null
        val raw = try { hex.chunked(2).map { it.toInt(16).toByte() } } catch (_: NumberFormatException) { return null }
        val b = raw.chunked(4).flatMap { it.reversed() }
        if (b.size == 4) return b
        // IPv4 inside IPv6: ::ffff:a.b.c.d, and 64:ff9b::a.b.c.d on mobile data without IPv4.
        val mapped = b.take(10).all { it == 0.toByte() } && b[10] == 0xff.toByte() && b[11] == 0xff.toByte()
        val nat64 = b.take(12) == listOf<Byte>(0, 0x64, 0xff.toByte(), 0x9b.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
        return if (mapped || nat64) b.drop(12) else b
    }

    private fun loopback(a: List<Byte>) =
        if (a.size == 4) a[0] == 127.toByte() else a.take(15).all { it == 0.toByte() } && a[15] == 1.toByte()

    /** Connections that are up or being made; ones to the phone itself don't count. */
    fun parse(out: String): Set<Link> {
        var udp = false
        val found = LinkedHashSet<Link>()
        for (line in out.lineSequence()) {
            if (line.startsWith("@@")) { udp = line == "@@udp"; continue }
            val f = line.trim().split(Regex("\\s+"))
            if (f.size < 8 || !f[0].endsWith(":")) continue
            if (!udp && f[3] != "01" && f[3] != "02") continue
            val port = f[2].substringAfter(':').toIntOrNull(16) ?: continue
            val a = address(f[2].substringBefore(':')) ?: continue
            val uid = f[7].toIntOrNull() ?: continue
            if (port == 0 || a.all { it == 0.toByte() } || loopback(a)) continue
            found += Link(uid, udp, a, port)
        }
        return found
    }

    /** Home networks, link-local and multicast: never out on the internet. */
    fun local(a: List<Byte>): Boolean {
        val x = a[0].toInt() and 0xff
        val y = a[1].toInt() and 0xff
        return if (a.size == 4) x == 10 || (x == 172 && y in 16..31) || (x == 192 && y == 168) || (x == 169 && y == 254) || (x == 100 && y in 64..127) || x >= 224
        else (x and 0xfe) == 0xfc || (x == 0xfe && (y and 0xc0) == 0x80) || x == 0xff
    }

    /** Who announces which addresses. */
    class Owners(text: String) {
        private class Net(val bytes: ByteArray, val bits: Int, val owner: String)
        private val nets = ArrayList<Net>()
        private val known = HashMap<List<Byte>, String>()

        init {
            var owner = ""
            for (l in text.lineSequence()) when {
                l.isEmpty() || l[0] == '#' -> Unit
                l[0] == '@' -> owner = l.drop(1)
                // Numbers only, so this never asks a DNS server.
                l[0].isDigit() || ':' in l -> nets += Net(InetAddress.getByName(l.substringBefore('/')).address, l.substringAfter('/').toInt(), owner)
            }
        }

        private fun inside(a: List<Byte>, n: Net): Boolean {
            if (a.size != n.bytes.size) return false
            val whole = n.bits / 8
            for (i in 0 until whole) if (a[i] != n.bytes[i]) return false
            val rest = n.bits % 8
            if (rest == 0) return true
            val mask = 0xff shl (8 - rest) and 0xff
            return (a[whole].toInt() and mask) == (n.bytes[whole].toInt() and mask)
        }

        /** The most exact entry wins: Google rents out addresses inside its own range. "" when not on the list. */
        fun of(a: List<Byte>): String = known.getOrPut(a) { nets.filter { inside(a, it) }.maxByOrNull { it.bits }?.owner.orEmpty() }
    }

    fun text(a: List<Byte>): String = InetAddress.getByAddress(a.toByteArray()).hostAddress.orEmpty()

    /** The app's own number, whatever user or profile it runs in. Numbers from 20000 are an app's ad sandbox. */
    fun appId(uid: Int): Int = (uid % 100000).let { if (it in 20000..29999) it - 10000 else it }

    /** Everything seen since the screen was opened, and whether it is still there. */
    fun merge(seen: Map<Link, Boolean>, now: Set<Link>): Map<Link, Boolean> {
        val all = LinkedHashMap<Link, Boolean>()
        for (l in seen.keys) all[l] = l in now
        for (l in now) all[l] = true
        return all
    }
}

private data class Talker(val appId: Int, val pkg: String?, val label: String, val system: Boolean, val links: List<Pair<TalkCore.Link, Boolean>>) {
    val live = links.count { it.second }
}

private object NetTalk {
    @Volatile private var owners: TalkCore.Owners? = null

    fun owners(context: Context): TalkCore.Owners = owners
        ?: TalkCore.Owners(context.assets.open("net/owners.txt").use { String(it.readBytes()) }).also { owners = it }

    /** [pkg] is null for the parts of Android that are not an app. */
    fun talkers(context: Context, seen: Map<TalkCore.Link, Boolean>): List<Talker> {
        val pm = context.packageManager
        return seen.entries.groupBy { TalkCore.appId(it.key.uid).let { id -> if (id < 10000) 0 else id } }.map { (id, entries) ->
            val links = entries.map { it.key to it.value }.sortedByDescending { it.second }
            val pkgs = if (id < 10000) emptyList() else pm.getPackagesForUid(id)?.sorted().orEmpty()
            val info = pkgs.firstNotNullOfOrNull { try { pm.getApplicationInfo(it, 0) } catch (_: Exception) { null } }
            Talker(
                id, info?.packageName,
                when {
                    info != null -> pm.getApplicationLabel(info).toString()
                    id < 10000 -> context.getString(R.string.auto_talk_android)
                    else -> context.getString(R.string.auto_talk_other, id)
                },
                info != null && (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0, links,
            )
        }.sortedWith(compareByDescending<Talker> { it.live > 0 }.thenBy { it.label.lowercase() })
    }
}

/** Tweaks tab: which apps are online, with whom, and a button to cut one off. */
@Composable
fun NetTalkCard() {
    val theme = currentTheme()
    var rooted by remember { mutableStateOf<Boolean?>(null) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { rooted = ForeignRoot.isRooted() }

    InfoCard(tr(R.string.auto_talk_title)) {
        Text(tr(R.string.auto_talk_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        when (rooted) {
            null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            false -> Text(tr(R.string.auto_root_tool_needs_root), color = theme.mutedText, fontSize = 13.sp)
            true -> Button(
                onClick = { open = true },
                colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
            ) { Text(tr(R.string.auto_talk_look), fontWeight = FontWeight.Bold) }
        }
    }
    if (open) NetTalkDialog { open = false }
}

@Composable
private fun NetTalkDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var talkers by remember { mutableStateOf<List<Talker>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var openId by remember { mutableStateOf<Int?>(null) }
    var rules by remember { mutableStateOf<Map<String, FirewallCore.Rule>?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Talker?>(null) }
    var names by remember { mutableStateOf<Map<List<Byte>, String>>(emptyMap()) }
    val owners = remember { mutableStateOf<TalkCore.Owners?>(null) }

    LaunchedEffect(Unit) { rules = AppFirewall.state().status.rules }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val own = NetTalk.owners(context)
            val p = ForeignRoot.start(TalkCore.COMMAND)
            if (p == null) { failed = true; return@withContext }
            try {
                val ask = p.outputStream
                val answer = p.inputStream.bufferedReader()
                var seen = emptyMap<TalkCore.Link, Boolean>()
                while (isActive) {
                    ask.write('\n'.code)
                    ask.flush()
                    val out = StringBuilder()
                    while (true) {
                        val line = answer.readLine() ?: throw java.io.EOFException()
                        if (line == "@@end") break
                        out.append(line).append('\n')
                    }
                    seen = TalkCore.merge(seen, TalkCore.parse(out.toString()))
                    owners.value = own
                    talkers = NetTalk.talkers(context, seen)
                    delay(2000)
                }
            } catch (_: java.io.IOException) {
                failed = true
            } finally {
                p.destroy()
            }
        }
    }

    fun setBlocked(t: Talker, block: Boolean) {
        val pkg = t.pkg ?: return
        val before = rules ?: return
        if (saving) return
        val after = if (block) before + (pkg to FirewallCore.Rule(pkg, wifi = true, data = true)) else before - pkg
        rules = after
        saving = true
        scope.launch {
            if (!AppFirewall.save(after.values)) {
                rules = before
                Toast.makeText(context, context.getString(R.string.fw_failed), Toast.LENGTH_LONG).show()
            }
            saving = false
        }
    }

    fun lookUp(t: Talker) = scope.launch(Dispatchers.IO) {
        for (a in t.links.map { it.first.address }.distinct()) {
            if (a in names) continue
            val name = try { InetAddress.getByAddress(a.toByteArray()).canonicalHostName } catch (_: Exception) { null }
            // Without a name Java hands the number back.
            val shown = if (name == null || name == TalkCore.text(a)) context.getString(R.string.auto_talk_no_name) else name
            withContext(Dispatchers.Main) { names = names + (a to shown) }
        }
    }

    ScriptDialog(tr(R.string.auto_talk_title), onDismiss) {
        Text(tr(R.string.auto_talk_how), color = Color.Gray, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val list = talkers
        when {
            failed -> Text(tr(R.string.auto_crash_failed), color = Color(0xFFFCA5A5), fontSize = 13.sp)
            list == null -> Text(tr(R.string.ba_checking), color = Color.Gray, fontSize = 13.sp)
            list.isEmpty() -> Text(tr(R.string.auto_talk_quiet), color = Color.Gray, fontSize = 13.sp)
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(list.orEmpty(), key = { it.appId }) { t ->
                val expanded = openId == t.appId
                val rule = t.pkg?.let { rules?.get(it) }
                Column(modifier = Modifier.fillMaxWidth().clickable { openId = if (expanded) null else t.appId }.padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(t.label, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (t.live > 0) tr(R.string.auto_talk_live, t.live) else tr(R.string.auto_talk_was),
                                color = if (t.live > 0) Color(0xFF4ADE80) else Color.Gray, fontSize = 12.sp,
                            )
                            Text(
                                t.links.map { ownerText(it.first, owners.value) }.distinct().joinToString(" · "),
                                color = Color(0xFFD4D4D8), fontSize = 12.sp, maxLines = if (expanded) 6 else 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (t.pkg != null && t.pkg != context.packageName && rules != null) {
                            val blocked = rule != null
                            TalkChip(tr(if (blocked) R.string.auto_wake_blocked else R.string.auto_wake_block), blocked) {
                                if (blocked) setBlocked(t, false) else if (t.system) confirm = t else setBlocked(t, true)
                            }
                        }
                    }
                    if (expanded) {
                        for ((l, live) in t.links) Column(modifier = Modifier.padding(start = 10.dp, top = 6.dp)) {
                            Text(
                                "${ownerText(l, owners.value)} · ${TalkCore.text(l.address)} · ${if (l.udp) "UDP" else "TCP"} ${l.port}",
                                color = if (live) Color(0xFFD4D4D8) else Color.Gray, fontSize = 12.sp,
                            )
                            names[l.address]?.let { Text(it, color = Color.Gray, fontSize = 11.sp) }
                        }
                        TextButton(onClick = { lookUp(t) }) { Text(tr(R.string.auto_talk_names), color = theme.accent, fontWeight = FontWeight.Bold) }
                        Text(tr(R.string.auto_talk_names_desc), color = Color.Gray, fontSize = 11.sp)
                    }
                }
            }
        }
    }
    confirm?.let { t ->
        ConfirmActionDialog(
            title = t.label,
            message = tr(R.string.auto_talk_system),
            confirmText = tr(R.string.auto_wake_block),
            onConfirm = { confirm = null; setBlocked(t, true) },
            onDismiss = { confirm = null },
        )
    }
}

@Composable
private fun ownerText(l: TalkCore.Link, owners: TalkCore.Owners?): String =
    if (TalkCore.local(l.address)) tr(R.string.auto_talk_local)
    else owners?.of(l.address)?.ifEmpty { null } ?: tr(R.string.auto_talk_unknown)

@Composable
private fun TalkChip(label: String, blocked: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (blocked) Color(0xFF7F1D1D) else Color(0xFF2A2A35))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(label, color = if (blocked) Color(0xFFFCA5A5) else Color(0xFFD4D4D8), fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

package com.sovereignlabs.probe

import android.content.pm.PackageManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.DataInputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sovereign Root Probe — a stranger app's-eye view of Sovereign root.
 *
 * Standalone tester app (founder decision 2026-10-26; spec:
 * drawer/beta-root-probe-app-2026-10-26.md). Its own package and uid,
 * on purpose: the daemon must treat it exactly like any third-party
 * app, or the test proves nothing. All checks are read-only.
 *
 * Verdict doctrine: the banner states the precise truth; the words
 * ROOTED / NOT ROOTED never appear bare.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ProbeScreen()
                }
            }
        }
    }
}

private data class ProbeRow(val label: String, val result: String, val good: Boolean)

private data class ProbeResults(
    val banner: String,
    val granted: Boolean,
    val rows: List<ProbeRow>,
    val details: String
)

private fun runProcess(argv: List<String>, timeoutSec: Long = 4): Pair<Int?, String> {
    return try {
        val p = ProcessBuilder(argv).redirectErrorStream(true).start()
        try {
            p.outputStream.close()
        } catch (ignored: Exception) {
            // our probes never write stdin; a held-open stdin would hang su
        }
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            null to out
        } else {
            p.exitValue() to out
        }
    } catch (e: Exception) {
        null to "(${e.javaClass.simpleName}: ${e.message ?: "no message"})"
    }
}

/** Connect to @sovereignd and try to read the daemon's first frame. */
private fun daemonKnock(): String {
    return try {
        LocalSocket().use { socket ->
            socket.connect(
                LocalSocketAddress("sovereignd", LocalSocketAddress.Namespace.ABSTRACT)
            )
            socket.soTimeout = 3000
            val input = DataInputStream(socket.inputStream)
            val len = try {
                input.readInt()
            } catch (e: Exception) {
                -1
            }
            when {
                len in 1..4096 -> {
                    val buf = ByteArray(len)
                    input.readFully(buf)
                    "daemon answered, first frame: \"" + buf.toString(Charsets.UTF_8) + "\""
                }
                len == 0 -> "daemon answered, then closed with an empty frame"
                else -> "daemon accepted the connection, then closed without a frame (refused)"
            }
        }
    } catch (e: Exception) {
        "no answer (${e.javaClass.simpleName})"
    }
}

private fun runChecks(context: android.content.Context): ProbeResults {
    val rows = mutableListOf<ProbeRow>()
    val details = StringBuilder()

    // 1) Sovereign installed?
    var sovereignVersion: String? = null
    try {
        val pi = context.packageManager.getPackageInfo("com.sovereign.app", 0)
        sovereignVersion = pi.versionName ?: "?"
    } catch (e: PackageManager.NameNotFoundException) {
        sovereignVersion = null
    }
    rows.add(
        ProbeRow(
            "Sovereign installed",
            if (sovereignVersion != null) "yes (version $sovereignVersion)" else "no",
            sovereignVersion != null
        )
    )

    // 2) Daemon knock
    val knock = daemonKnock()
    details.appendLine("--- daemon knock ---").appendLine(knock)
    val daemonAnswered = !knock.startsWith("no answer")
    rows.add(
        ProbeRow(
            "Daemon knock (@sovereignd)",
            when {
                knock.contains("first frame") -> "answered — see details"
                daemonAnswered -> "answered, this app refused"
                else -> "no answer"
            },
            daemonAnswered
        )
    )

    // 3) su discovery — what THIS app can see, which is the point
    val candidates = listOf(
        "/system/bin/su", "/system/xbin/su", "/su/bin/su", "/vendor/bin/su",
        "/sbin/su", "/system/sbin/su", "/data/local/su", "/data/local/bin/su",
        "/data/local/xbin/su", "/data/local/tmp/su"
    )
    val pathDirs = (System.getenv("PATH") ?: "").split(":").filter { it.isNotBlank() }
    val found = mutableListOf<String>()
    for (dir in pathDirs) {
        if (File(dir, "su").exists()) found.add("$dir/su (on PATH)")
    }
    for (c in candidates) {
        if (File(c).exists()) found.add(c)
    }
    details.appendLine("--- su discovery ---")
    details.appendLine("PATH: ${pathDirs.joinToString(":")}")
    details.appendLine("visible su files: ${if (found.isEmpty()) "(none)" else found.joinToString(", ")}")
    rows.add(
        ProbeRow(
            "su visible to this app",
            if (found.isEmpty()) "none found" else found.joinToString(", "),
            found.isNotEmpty()
        )
    )

    // 4) su exec attempt, verbatim
    val (exit, out) = runProcess(listOf("su", "-c", "id"))
    details.appendLine("--- su -c id ---")
    details.appendLine("exit: ${exit ?: "(timeout / failed to start)"}")
    details.appendLine("output: $out")
    val granted = exit == 0 && out.contains("uid=0")
    rows.add(
        ProbeRow(
            "su -c id",
            when {
                granted -> "answered uid=0"
                exit == null -> "did not run / timed out"
                else -> "exit $exit"
            },
            granted
        )
    )

    // 5) Device facts via normal routes
    val slot = runProcess(listOf("getprop", "ro.boot.slot_suffix")).second.trim()
    val enforceRaw = runProcess(listOf("getenforce")).second.trim()
    val enforce = enforceRaw.takeIf { it == "Enforcing" || it == "Permissive" }
    rows.add(ProbeRow("Device", "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})", true))
    rows.add(ProbeRow("Build", Build.FINGERPRINT, true))
    rows.add(ProbeRow("Slot", slot.ifBlank { "unreadable" }, slot.isNotBlank()))
    rows.add(
        ProbeRow(
            "SELinux (app reader)",
            enforce ?: "unreadable",
            enforce != null
        )
    )
    details.appendLine("--- device facts ---")
    details.appendLine("slot raw: $slot")
    details.appendLine("getenforce raw: $enforceRaw")

    // Verdict — the precise truth, never a bare ROOTED / NOT ROOTED
    val banner = when {
        granted ->
            "Root is ACTIVE for this app — su returned uid=0."
        sovereignVersion == null ->
            "Sovereign not found on this device."
        daemonAnswered ->
            "Sovereign's own root is live. Root for other apps is NOT ACTIVE YET — it arrives with the Grants update. This app is not granted, and that is correct for now."
        else ->
            "Sovereign is installed, but its root daemon did not answer. Root for other apps is NOT ACTIVE YET — it arrives with the Grants update."
    }
    return ProbeResults(banner, granted, rows, details.toString())
}

@Composable
private fun ProbeScreen() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var runToken by remember { mutableStateOf(0) }
    var results by remember { mutableStateOf<ProbeResults?>(null) }
    var showDetails by remember { mutableStateOf(false) }

    LaunchedEffect(runToken) {
        results = null
        results = withContext(Dispatchers.IO) { runChecks(context) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Image(
            painter = painterResource(R.drawable.probe_icon),
            contentDescription = "Sovereign fox",
            modifier = Modifier.size(84.dp)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text("SOVEREIGN ROOT PROBE", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            "What a stranger app can see of Sovereign's root.",
            color = Color.Gray, fontSize = 13.sp
        )
        Spacer(modifier = Modifier.height(12.dp))

        val r = results
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = if (r?.granted == true) Color(0xFF14532D) else Color(0xFF3B2F0B)
            )
        ) {
            Text(
                text = r?.banner ?: "Running checks…",
                modifier = Modifier.padding(12.dp),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.height(12.dp))

        if (r != null) {
            for (row in r.rows) {
                Text(
                    text = row.label,
                    color = Color.Gray, fontSize = 12.sp
                )
                Text(
                    text = row.result,
                    color = if (row.good) Color(0xFF4ADE80) else Color(0xFFF87171),
                    fontSize = 14.sp, fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            Spacer(modifier = Modifier.height(4.dp))
            Button(onClick = { showDetails = !showDetails }) {
                Text(if (showDetails) "Hide details" else "Show details")
            }
            if (showDetails) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(text = r.details, fontSize = 11.sp, color = Color.LightGray)
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = { runToken++ },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Run checks again")
        }
    }
}

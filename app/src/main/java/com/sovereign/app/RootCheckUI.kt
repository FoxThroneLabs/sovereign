package com.sovereign.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * RootCheckScreen — Tools → Root Check (founder direction 2026-10-26,
 * evidence tiers adopted 2026-10-27 from the Veyra takes).
 *
 * Every fact on this screen is labeled by how it was established:
 *   PROVEN   — a live probe answered (socket knock, exec output)
 *   INFERRED — indirect evidence (an installed manager package)
 * The verdict words follow the house rule: SOVEREINED renders green
 * in every style; "Ruled by Others" keeps the theme coloring.
 *
 * The third-party line is stated plainly: third-party root runs
 * through the Grants door - no app gets root without the owner's
 * verdict - and this screen says so instead of implying otherwise.
 */
private data class RootFact(
    val label: String,
    val value: String,
    val good: Boolean,
    val tier: String,
    val basis: String
,
    val wide: Boolean = false
)

private fun localGetenforce(): String? {
    return try {
        val p = ProcessBuilder("getenforce").redirectErrorStream(true).start()
        try {
            p.outputStream.close()
        } catch (ignored: Exception) {
            // best effort
        }
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(4, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            null
        } else {
            out.trim().ifBlank { null }
        }
        // NOTE: getenforce prints its own error text when the app
        // domain may not read the status; callers treat anything that
        // is not Enforcing/Permissive as "Unknown" and quote the raw
        // text in the basis line instead of showing it as the value.
    } catch (e: Exception) {
        null
    }
}

@Composable
fun RootCheckScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var runToken by remember { mutableStateOf(0) }
    var checking by remember { mutableStateOf(true) }
    var detection by remember { mutableStateOf<RootDetection?>(null) }
    var facts by remember { mutableStateOf<List<RootFact>>(emptyList()) }

    LaunchedEffect(runToken) {
        checking = true
        withContext(Dispatchers.IO) {
            val det = RootProviders.detect(context)
            val rows = mutableListOf<RootFact>()

            val sovereign = det.provider == RootProvider.SOVEREIGN
            rows.add(
                RootFact(
                    "Daemon socket",
                    if (sovereign) "Answered" else "No answer",
                    sovereign,
                    "PROVEN",
                    "the @sovereignd abstract socket accepted a connection just now"
                )
            )

            val idRes = SovereignSu.execShell("id")
            val idLine = idRes.stdoutText.trim().lineSequence().firstOrNull()
            if (idRes.daemonError == null && idLine != null && idLine.contains("uid=0")) {
                rows.add(
                    RootFact(
                        "Root exec",
                        idLine,
                        true,
                        "PROVEN",
                        "sovereignd ran `id` for this screen and this is its verbatim output",
                        wide = true
                    )
                )
            } else {
                rows.add(
                    RootFact(
                        "Root exec",
                        "Unavailable",
                        false,
                        "PROVEN",
                        "sovereignd did not produce a uid=0 answer (error: ${idRes.daemonError ?: "exit ${idRes.exitCode}"})"
                    )
                )
            }

            when (det.tier) {
                RootTier.PROVEN -> rows.add(
                    RootFact(
                        "Provider",
                        det.provider.name,
                        true,
                        "PROVEN",
                        "a working root answered, attributed by its manager app"
                    )
                )
                RootTier.DETECTED -> rows.add(
                    RootFact(
                        "Provider",
                        det.provider.name,
                        false,
                        "INFERRED",
                        "a root manager package is installed, but no su answered this app"
                    )
                )
                RootTier.NONE -> rows.add(
                    RootFact(
                        "Provider",
                        "None found",
                        false,
                        "INFERRED",
                        "no su answered and no known manager package is installed"
                    )
                )
            }

            // Round 7: ask the daemon first. The kernel refuses the
            // selinuxfs status read to the app process (proven on-device
            // 2026-10-28); sovereignd holds the Stage A.17 grant and
            // answers for itself. The app-side reader remains as the
            // fallback for foreign roots, where no sovereignd exists.
            val daemonEnforce = SovereignSu.execShell("getenforce").stdoutText.trim()
                .lineSequence().firstOrNull()?.trim()
                ?.takeIf { it == "Enforcing" || it == "Permissive" }
            val enforceRaw = localGetenforce()
            val localEnforce = enforceRaw?.takeIf { it == "Enforcing" || it == "Permissive" }
            val enforce = daemonEnforce ?: localEnforce
            rows.add(
                RootFact(
                    "SELinux",
                    enforce ?: "Unknown",
                    enforce == "Enforcing",
                    if (daemonEnforce != null) "PROVEN" else "INFERRED",
                    if (daemonEnforce != null) {
                        "sovereignd ran `getenforce` for this screen and this is its verbatim answer; the app-side reader is refused this status by the kernel"
                    } else if (localEnforce != null) {
                        "as reported by the app-side reader; system props can be spoofed"
                    } else {
                        "the app-side reader could not read the status" +
                            (if (enforceRaw != null) " (reader said: $enforceRaw)" else "") +
                            "; the mode is proven separately by the root receipt, not by this row"
                    },
                    wide = true
                )
            )

            detection = det
            facts = rows
            checking = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onBack() }
                .padding(vertical = 4.dp)
        ) {
            Text(text = "← Back to Tools", color = Color(0xFFF97316), fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(8.dp))
        TabHeader("🛡️", "ROOT CHECK", "What rules this phone — and how we know.")
        InfoCard("Verdict") {
            val det = detection
            if (checking || det == null) {
                Text(text = "Checking…", color = Color.Gray, fontSize = 14.sp)
            } else {
                Text(
                    text = det.label,
                    color = if (det.label == "SOVEREINED") Color(0xFF4ADE80) else Color(0xFFF97316),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                if (det.detail.isNotBlank()) {
                    Text(text = det.detail, color = Color.Gray, fontSize = 13.sp)
                }
                Spacer(modifier = Modifier.height(6.dp))
                val line = when (det.provider) {
                    RootProvider.SOVEREIGN ->
                        "Third-party root access: live through the Grants door — no app gets root without your verdict, and silence is a denial."
                    RootProvider.MAGISK, RootProvider.KERNELSU, RootProvider.APATCH, RootProvider.UNKNOWN_SU ->
                        "Third-party root access: provided by the foreign root above — apps go through that provider's own grant prompts, not Sovereign's."
                    RootProvider.NONE ->
                        "Third-party root access: none — no root provider is active for any app."
                }
                Text(text = line, color = Color.Gray, fontSize = 12.sp)
            }
        }
        InfoCard("Root method") {
            Text(
                text = "Sovereign currently runs on Magisk, which you install " +
                    "separately. When root works here, Magisk is doing the work — " +
                    "we don't bundle Magisk or pass its root off as ours.",
                color = Color.Gray, fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Our own Sovereign root is still experimental and not shipped " +
                    "yet — it continues in development behind the scenes, and we " +
                    "won't call it Magisk-level until it's proven on real phones.",
                color = Color.Gray, fontSize = 12.sp
            )
        }
        InfoCard("Evidence") {
            if (facts.isEmpty()) {
                Text(text = "Running the probes…", color = Color.Gray, fontSize = 13.sp)
            } else {
                for (fact in facts) {
                    if (fact.wide) {
                        Text(text = fact.label, color = Color.Gray, fontSize = 14.sp)
                        Text(
                            text = fact.value,
                            color = if (fact.good) Color(0xFF4ADE80) else Color(0xFFF87171),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        StatusRow(fact.label, fact.value, fact.good)
                    }
                    Text(
                        text = "${fact.tier} — ${fact.basis}",
                        color = Color.Gray,
                        fontSize = 10.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = { runToken++ },
            enabled = !checking,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = if (checking) "Checking…" else "Run again", fontWeight = FontWeight.Bold)
        }
    }
}

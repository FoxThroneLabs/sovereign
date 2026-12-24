package com.sovereign.app

import androidx.compose.ui.res.stringResource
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
            // Sovereign's own kernel-patch method (KernelPatch trusting this app).
            val kernelPatch = det.ownEngine && det.provider == RootProvider.APATCH
            rows.add(
                if (det.ownEngine && !sovereign) RootFact(
                    tr(R.string.rc_daemon_socket),
                    tr(R.string.rc_not_in_use),
                    true,
                    "PROVEN",
                    if (kernelPatch) tr(R.string.rc_socket_not_needed_kernel_patch)
                    else tr(R.string.rc_the_sovereignd_socket_did_not_answer)
                ) else RootFact(
                    tr(R.string.rc_daemon_socket),
                    if (sovereign) tr(R.string.rc_answered) else tr(R.string.rc_no_answer),
                    sovereign,
                    "PROVEN",
                    tr(R.string.rc_the_sovereignd_abstract_socket_accepted_a)
                )
            )

            val idRes = SovereignSu.execShell("id")
            val idLine = idRes.stdoutText.trim().lineSequence().firstOrNull()
            val daemonRoot = idRes.daemonError == null && idLine != null && idLine.contains("uid=0")
            // No daemon answer: on a proven non-daemon root (incl. Sovereign's own
            // Magisk engine) ask that root's su instead, so the row reports the
            // root that actually rules the phone rather than "Unavailable".
            val engineId = if (!daemonRoot && det.tier == RootTier.PROVEN &&
                det.provider != RootProvider.SOVEREIGN
            ) {
                ForeignRoot.execute("id")?.output?.trim()?.lineSequence()?.firstOrNull()
                    ?.takeIf { it.contains("uid=0") }
            } else null
            if (daemonRoot && idLine != null) {
                rows.add(
                    RootFact(
                        tr(R.string.rc_root_exec),
                        idLine,
                        true,
                        "PROVEN",
                        tr(R.string.rc_sovereignd_ran_id_for_this_screen),
                        wide = true
                    )
                )
            } else if (engineId != null) {
                rows.add(
                    RootFact(
                        tr(R.string.rc_root_exec),
                        engineId,
                        true,
                        "PROVEN",
                        tr(R.string.rc_the_root_engine_s_su_ran),
                        wide = true
                    )
                )
            } else {
                rows.add(
                    RootFact(
                        tr(R.string.rc_root_exec),
                        tr(R.string.rc_unavailable),
                        false,
                        "PROVEN",
                        tr(R.string.rc_daemon_no_uid0, idRes.daemonError ?: tr(R.string.rc_exit_code, "${idRes.exitCode}"))
                    )
                )
            }

            when (det.tier) {
                RootTier.PROVEN -> rows.add(
                    RootFact(
                        tr(R.string.lbl_provider),
                        if (kernelPatch) tr(R.string.rp_sovereign_kernel_patch) else det.provider.name,
                        true,
                        "PROVEN",
                        if (kernelPatch) tr(R.string.rc_kernel_patch_answered)
                        else tr(R.string.rc_a_working_root_answered_attributed_by)
                    )
                )
                RootTier.DETECTED -> rows.add(
                    RootFact(
                        tr(R.string.lbl_provider),
                        det.provider.name,
                        false,
                        "INFERRED",
                        tr(R.string.rc_a_root_manager_package_is_installed)
                    )
                )
                RootTier.NONE -> rows.add(
                    RootFact(
                        tr(R.string.lbl_provider),
                        tr(R.string.rc_none_found),
                        false,
                        "INFERRED",
                        tr(R.string.rc_no_su_answered_and_no_known)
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
                    enforce ?: tr(R.string.sv_unknown),
                    enforce == "Enforcing",
                    if (daemonEnforce != null) "PROVEN" else "INFERRED",
                    if (daemonEnforce != null) {
                        tr(R.string.rc_sovereignd_ran_getenforce_for_this_screen)
                    } else if (localEnforce != null) {
                        tr(R.string.rc_as_reported_by_the_app_side)
                    } else {
                        if (enforceRaw != null) tr(R.string.rc_reader_failed_said, enforceRaw)
                        else tr(R.string.rc_reader_failed)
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
            Text(text = stringResource(R.string.back_to_tools), color = Color(0xFFF97316), fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(8.dp))
        TabHeader("🛡️", tr(R.string.rc_root_check), tr(R.string.rc_what_rules_this_phone_and_how))
        InfoCard(stringResource(R.string.lbl_verdict)) {
            val det = detection
            if (checking || det == null) {
                Text(text = stringResource(R.string.checking), color = Color.Gray, fontSize = 14.sp)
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
                        tr(R.string.rc_third_party_root_access_live_through)
                    RootProvider.MAGISK, RootProvider.KERNELSU, RootProvider.APATCH, RootProvider.UNKNOWN_SU ->
                        if (det.ownEngine && det.provider == RootProvider.APATCH)
                            tr(R.string.rc_third_party_root_access_kernel_patch)
                        else if (det.ownEngine)
                            tr(R.string.rc_third_party_root_access_through_throne)
                        else
                            tr(R.string.rc_third_party_root_access_provided_by)
                    RootProvider.NONE ->
                        tr(R.string.rc_third_party_root_access_none_no)
                }
                Text(text = line, color = Color.Gray, fontSize = 12.sp)
            }
        }
        InfoCard(stringResource(R.string.lbl_evidence)) {
            if (facts.isEmpty()) {
                Text(text = stringResource(R.string.running_the_probes), color = Color.Gray, fontSize = 13.sp)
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
                        // tier stays the internal PROVEN/INFERRED token; localized for display only
                        text = "${when (fact.tier) {
                            "PROVEN" -> tr(R.string.rc_tier_proven)
                            "INFERRED" -> tr(R.string.rc_tier_inferred)
                            else -> fact.tier
                        }} — ${fact.basis}",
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
            Text(text = if (checking) tr(R.string.checking) else tr(R.string.run_again), fontWeight = FontWeight.Bold)
        }
    }
}

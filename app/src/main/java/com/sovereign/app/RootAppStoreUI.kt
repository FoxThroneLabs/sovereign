package com.sovereign.app

import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
// ─────────────────────────────────────────────────────────────────────────────
// Sovereign Root App Store — UI layer.
//
// STATUS: built 2026-10-21 at Nathanael's direction; integrated and live.
//
// This file is the presentation layer only. The real store machinery lives in
// the caller (the Root App Store card in Sovereign.kt): the live catalog is
// fetched through RootAppRepositoryClient, and verified installs run through
// RootAppInstaller, which downloads the official APK, checks its hash and
// signing certificate, and confirms the install through the package manager.
//
// This file deliberately contains:
// - no network calls
// - no APK downloads
// - no root commands
// - no install action
//
// Every button is a callback, so the UI stays reviewable in Studio previews and
// the caller owns catalog, download, verification, and install.
// ─────────────────────────────────────────────────────────────────────────────

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How an entry may be obtained from the Root App Store. */
enum class RootAppStoreAvailability {
    /** Official APK and both verification hashes are ready. */
    VERIFIED_INSTALL,

    /** The app belongs in the catalog, but its official APK has not yet
     * completed Sovereign's download-and-hash verification pass. */
    VERIFICATION_PENDING,

    /** Paid or otherwise non-redistributable app. Sovereign links out and
     * never downloads or supplies the APK. */
    PLAY_LINK
}

/** UI-only installation state. Live values are supplied during integration. */
enum class RootAppInstallState {
    UNKNOWN,
    NOT_INSTALLED,
    INSTALLED_CURRENT,
    UPDATE_AVAILABLE
}

/** One row in the Root App Store catalog. */
data class RootAppStoreEntryUi(
    val name: String,
    val packageName: String,
    val developer: String,
    val license: String,
    val versionLabel: String,
    val rootNote: String,
    val sourceLabel: String,
    val availability: RootAppStoreAvailability,
    val installState: RootAppInstallState = RootAppInstallState.UNKNOWN,
    val sha256Label: String = tr(R.string.ras_awaiting_official_apk_verification),
    val certificateLabel: String = tr(R.string.ras_awaiting_official_apk_verification)
)

private enum class RootAppStoreFilter(
    val label: String
) {
    ALL("All"),
    READY("Ready"),
    PENDING("Pending"),
    PLAY("Play links")
}

/**
 * Preview catalog matching the sovereign-apps seed. The five free apps
 * below carry the versions and hashes recorded in the 2026-10-21
 * verification pass (official APKs downloaded from the developers' own
 * GitHub releases, hashed locally, signing certs extracted with
 * apksigner). At integration these are replaced by live catalog data.
 */
val ROOT_APP_STORE_PREVIEW_ENTRIES get() = listOf(
    RootAppStoreEntryUi(
        name = "AdAway",
        packageName = "org.adaway",
        developer = "AdAway",
        license = "GPL-3.0",
        versionLabel = "v6.1.4",
        rootNote = tr(R.string.ras_system_wide_ad_blocking_via_the),
        sourceLabel = tr(R.string.ras_official_github_releases),
        availability = RootAppStoreAvailability.VERIFIED_INSTALL,
        sha256Label = "09f8e1528a53e5ffad59e57a174e90d4e10c5092bf4f6a60ab6594f046614417",
        certificateLabel = "d647fdac42961502ac78f99919b8e1901747e8da78fe13e1eaba688fecc4c99e"
    ),
    RootAppStoreEntryUi(
        name = tr(R.string.rasu2_app_manager),
        packageName = "io.github.muntashirakon.AppManager",
        developer = "Muntashir Akon",
        license = "GPL-3.0",
        versionLabel = "v4.1.1",
        rootNote = tr(R.string.ras_tracker_blocking_permissions_and_app_ops),
        sourceLabel = tr(R.string.ras_official_github_releases),
        availability = RootAppStoreAvailability.VERIFIED_INSTALL,
        sha256Label = "2540d6d9352acd8b04d6210140630a380abb1bc46ad4745c89ad97603dee3c40",
        certificateLabel = "320c0c0fe8cef873f2b554cb88c837f1512589dcced50c5b25c43c04596760ab"
    ),
    RootAppStoreEntryUi(
        name = tr(R.string.rasu2_neo_backup),
        packageName = "com.machiav3lli.backup",
        developer = "NeoApplications",
        license = "GPL-3.0",
        versionLabel = "v8.3.18",
        rootNote = tr(R.string.ras_full_app_data_backups_that_only),
        sourceLabel = tr(R.string.ras_official_github_releases),
        availability = RootAppStoreAvailability.VERIFIED_INSTALL,
        sha256Label = "d2bd2fbd57bf1e99d12a40ba4418e66543a2983742f16b0f3509262f36f7b4f7",
        certificateLabel = "c94f10243c14d57dd69dede61c234bb5e8bb0704d61b45dafe496728ac32f378"
    ),
    RootAppStoreEntryUi(
        name = tr(R.string.rasu2_hail),
        packageName = "com.aistra.hail",
        developer = "aistra",
        license = "GPL-3.0",
        versionLabel = "v1.11.0",
        rootNote = tr(R.string.ras_freeze_apps_completely_hide_or_disable),
        sourceLabel = tr(R.string.ras_official_github_releases),
        availability = RootAppStoreAvailability.VERIFIED_INSTALL,
        sha256Label = "3be0c4a210b0472198ea3b675fcbd5720fa16288dcff119557644ea947003236",
        certificateLabel = "17c2463c1e002b99cb502cdcda067e8352c630ffc4d7af3fd442926e54dd3e78"
    ),
    RootAppStoreEntryUi(
        name = tr(R.string.rasu2_sd_maid_se),
        packageName = "eu.darken.sdmse",
        developer = "d4rken",
        license = "GPL-3.0",
        versionLabel = "v2.2.2-rc0",
        rootNote = tr(R.string.ras_deep_cleaning_of_leftovers_ordinary_cleaners),
        sourceLabel = tr(R.string.ras_official_github_releases),
        availability = RootAppStoreAvailability.VERIFIED_INSTALL,
        sha256Label = "11b5b9084c27ab3b30db47c92f403129244c178e81e07c0bb0ffbb64a9bb1bb6",
        certificateLabel = "f490032be5383f55900495fa7fc207ece2e786a5c2c6cc52027b99548a9ce938"
    ),
    RootAppStoreEntryUi(
        name = tr(R.string.rasu2_swift_backup),
        packageName = "org.swiftapps.swiftbackup",
        developer = "SwiftApps",
        license = tr(R.string.ras_proprietary),
        versionLabel = tr(R.string.rasb_available_from_google_play),
        rootNote = tr(R.string.ras_premium_backup_sovereign_links_out_and),
        sourceLabel = "Google Play",
        availability = RootAppStoreAvailability.PLAY_LINK,
        sha256Label = tr(R.string.ras_not_applicable_play_link_only),
        certificateLabel = tr(R.string.ras_not_applicable_play_link_only)
    )
)

@Composable
private fun RootAppStoreCard(
    title: String,
    accent: Color,
    body: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1F2937))
            .padding(16.dp)
    ) {
        Text(
            title,
            color = accent,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        body()
    }
}

@Composable
private fun RootAppStoreBadge(
    text: String,
    color: Color
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        FitText(
            text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            softWrap = false,
            maxLines = 1
        )
    }
}

private fun RootAppStoreEntryUi.availabilityLabel(): String {
    return when (availability) {
        RootAppStoreAvailability.VERIFIED_INSTALL -> tr(R.string.rasu2_verified)
        RootAppStoreAvailability.VERIFICATION_PENDING -> tr(R.string.rasu2_verifying)
        RootAppStoreAvailability.PLAY_LINK -> tr(R.string.rasu_play_link)
    }
}

private fun RootAppStoreEntryUi.availabilityColor(): Color {
    return when (availability) {
        RootAppStoreAvailability.VERIFIED_INSTALL -> Color(0xFF22C55E)
        RootAppStoreAvailability.VERIFICATION_PENDING -> Color(0xFFF59E0B)
        RootAppStoreAvailability.PLAY_LINK -> Color(0xFF60A5FA)
    }
}

private fun RootAppStoreEntryUi.actionLabel(): String {
    return when (availability) {
        RootAppStoreAvailability.PLAY_LINK -> tr(R.string.rasu_open_play)
        RootAppStoreAvailability.VERIFICATION_PENDING -> tr(R.string.rasu2_verifying)
        RootAppStoreAvailability.VERIFIED_INSTALL -> when (installState) {
            RootAppInstallState.INSTALLED_CURRENT -> tr(R.string.sv_installed)
            RootAppInstallState.UPDATE_AVAILABLE -> tr(R.string.rasu2_update)
            RootAppInstallState.NOT_INSTALLED,
            RootAppInstallState.UNKNOWN -> tr(R.string.ff_install)
        }
    }
}

private fun RootAppStoreEntryUi.actionEnabled(): Boolean {
    return when (availability) {
        RootAppStoreAvailability.PLAY_LINK -> true
        RootAppStoreAvailability.VERIFICATION_PENDING -> false
        RootAppStoreAvailability.VERIFIED_INSTALL ->
            installState != RootAppInstallState.INSTALLED_CURRENT
    }
}

@Composable
private fun RootAppStoreActionButton(
    entry: RootAppStoreEntryUi,
    accent: Color,
    onInstallClick: (RootAppStoreEntryUi) -> Unit,
    onOpenPlayClick: (RootAppStoreEntryUi) -> Unit
) {
    Button(
        onClick = {
            if (entry.availability == RootAppStoreAvailability.PLAY_LINK) {
                onOpenPlayClick(entry)
            } else {
                onInstallClick(entry)
            }
        },
        enabled = entry.actionEnabled(),
        colors = ButtonDefaults.buttonColors(
            containerColor = accent,
            contentColor = Color.White,
            disabledContainerColor = Color(0xFF374151),
            disabledContentColor = Color(0xFF9CA3AF)
        )
    ) {
        Text(entry.actionLabel(), fontSize = 13.sp)
    }
}

@Composable
private fun RootAppStoreFilterChip(
    filter: RootAppStoreFilter,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) accent else Color(0xFF374151))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        FitText(
            locStatus(LocalContext.current, filter.label),
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            softWrap = false,
            maxLines = 1
        )
    }
}

@Composable
private fun RootAppStoreDetailRow(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, color = Color(0xFF9CA3AF), fontSize = 11.sp)
        Text(
            value,
            color = Color.White,
            fontSize = 13.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default
        )
        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
fun RootAppStoreDetailPanel(
    entry: RootAppStoreEntryUi,
    accent: Color = Color(0xFFF97316),
    onClose: () -> Unit = {},
    onInstallClick: (RootAppStoreEntryUi) -> Unit = {},
    onOpenSourceClick: (RootAppStoreEntryUi) -> Unit = {},
    onOpenPlayClick: (RootAppStoreEntryUi) -> Unit = {}
) {
    RootAppStoreCard(title = entry.name, accent = accent) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            RootAppStoreBadge(
                text = entry.availabilityLabel(),
                color = entry.availabilityColor()
            )
            Text(
                stringResource(R.string.close),
                color = accent,
                fontSize = 13.sp,
                modifier = Modifier.clickable { onClose() }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            autoTranslated(entry.rootNote),
            color = Color(0xFFD1D5DB),
            fontSize = 14.sp,
            lineHeight = 20.sp
        )
        Spacer(modifier = Modifier.height(14.dp))

        RootAppStoreDetailRow(tr(R.string.rasu_developer), entry.developer)
        RootAppStoreDetailRow(tr(R.string.rasu_package), entry.packageName, monospace = true)
        RootAppStoreDetailRow(tr(R.string.lbl_version), entry.versionLabel)
        RootAppStoreDetailRow(tr(R.string.lbl_license), entry.license)
        RootAppStoreDetailRow(tr(R.string.official_source), entry.sourceLabel)
        RootAppStoreDetailRow("SHA-256", entry.sha256Label, monospace = true)
        RootAppStoreDetailRow(
            tr(R.string.rasu_signing_certificate),
            entry.certificateLabel,
            monospace = true
        )

        if (entry.availability == RootAppStoreAvailability.VERIFICATION_PENDING) {
            Text(
                stringResource(R.string.this_entry_stays_locked_until_sovereign_has_down),
                color = Color(0xFFF59E0B),
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = { onOpenSourceClick(entry) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF374151),
                    contentColor = Color.White
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.official_source), fontSize = 13.sp)
            }
            Box(modifier = Modifier.weight(1f)) {
                RootAppStoreActionButton(
                    entry = entry,
                    accent = accent,
                    onInstallClick = onInstallClick,
                    onOpenPlayClick = onOpenPlayClick
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RootAppStoreRow(
    entry: RootAppStoreEntryUi,
    accent: Color,
    onEntryClick: (RootAppStoreEntryUi) -> Unit,
    onInstallClick: (RootAppStoreEntryUi) -> Unit,
    onOpenPlayClick: (RootAppStoreEntryUi) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF111827))
            .clickable { onEntryClick(entry) }
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        entry.name,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    RootAppStoreBadge(
                        text = entry.availabilityLabel(),
                        color = entry.availabilityColor()
                    )
                }
                Text(
                    "${entry.versionLabel} · ${entry.developer}",
                    color = Color(0xFF9CA3AF),
                    fontSize = 12.sp
                )
                Text(
                    autoTranslated(entry.rootNote),
                    color = Color(0xFFD1D5DB),
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                Text(
                    entry.packageName,
                    color = Color(0xFF6B7280),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(modifier = Modifier.width(10.dp))
            RootAppStoreActionButton(
                entry = entry,
                accent = accent,
                onInstallClick = onInstallClick,
                onOpenPlayClick = onOpenPlayClick
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RootAppStoreContent(
    accent: Color = Color(0xFFF97316),
    entries: List<RootAppStoreEntryUi> = ROOT_APP_STORE_PREVIEW_ENTRIES,
    onEntryClick: (RootAppStoreEntryUi) -> Unit = {},
    onInstallClick: (RootAppStoreEntryUi) -> Unit = {},
    onOpenSourceClick: (RootAppStoreEntryUi) -> Unit = {},
    onOpenPlayClick: (RootAppStoreEntryUi) -> Unit = {},
    onRefreshClick: () -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(RootAppStoreFilter.ALL) }
    var selectedEntry by remember { mutableStateOf<RootAppStoreEntryUi?>(null) }

    val shownEntries = remember(query, filter, entries) {
        entries.filter { entry ->
            val matchesQuery =
                entry.name.contains(query, ignoreCase = true) ||
                    entry.developer.contains(query, ignoreCase = true) ||
                    entry.packageName.contains(query, ignoreCase = true) ||
                    entry.rootNote.contains(query, ignoreCase = true)

            val matchesFilter = when (filter) {
                RootAppStoreFilter.ALL -> true
                RootAppStoreFilter.READY ->
                    entry.availability == RootAppStoreAvailability.VERIFIED_INSTALL
                RootAppStoreFilter.PENDING ->
                    entry.availability == RootAppStoreAvailability.VERIFICATION_PENDING
                RootAppStoreFilter.PLAY ->
                    entry.availability == RootAppStoreAvailability.PLAY_LINK
            }

            matchesQuery && matchesFilter
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        RootAppStoreCard(title = tr(R.string.rasu_verified_from_the_source), accent = accent) {
            Text(
                stringResource(R.string.root_apps_from_random_apk_sites_are_how_people_g),
                color = Color(0xFFD1D5DB),
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                stringResource(R.string.paid_apps_are_never_redistributed_they_link_out),
                color = Color(0xFF9CA3AF),
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = {
                Text(stringResource(R.string.search_root_apps), color = Color.Gray, fontSize = 13.sp)
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = accent,
                unfocusedBorderColor = Color.Gray,
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                cursorColor = accent
            )
        )

        Spacer(modifier = Modifier.height(10.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RootAppStoreFilter.values().forEach { item ->
                RootAppStoreFilterChip(
                    filter = item,
                    selected = filter == item,
                    accent = accent,
                    onClick = { filter = item }
                )
            }
            Text(
                stringResource(R.string.refresh),
                color = accent,
                fontSize = 13.sp,
                softWrap = false,
                maxLines = 1,
                modifier = Modifier
                    .clickable { onRefreshClick() }
                    .padding(vertical = 8.dp)
            )
        }

        selectedEntry?.let { entry ->
            Spacer(modifier = Modifier.height(14.dp))
            RootAppStoreDetailPanel(
                entry = entry,
                accent = accent,
                onClose = { selectedEntry = null },
                onInstallClick = onInstallClick,
                onOpenSourceClick = onOpenSourceClick,
                onOpenPlayClick = onOpenPlayClick
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (shownEntries.isEmpty()) {
            RootAppStoreCard(title = tr(R.string.sv_no_matches), accent = accent) {
                Text(
                    stringResource(R.string.no_root_app_store_entries_match_this_search_and),
                    color = Color(0xFF9CA3AF),
                    fontSize = 13.sp
                )
            }
        } else {
            shownEntries.forEach { entry ->
                RootAppStoreRow(
                    entry = entry,
                    accent = accent,
                    onEntryClick = {
                        selectedEntry = it
                        onEntryClick(it)
                    },
                    onInstallClick = onInstallClick,
                    onOpenPlayClick = onOpenPlayClick
                )
                Spacer(modifier = Modifier.height(10.dp))
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        RepoSearchSection(accent = accent)
    }
}

@Composable
fun RootAppStoreScreen(
    accent: Color = Color(0xFFF97316),
    entries: List<RootAppStoreEntryUi> = ROOT_APP_STORE_PREVIEW_ENTRIES,
    onEntryClick: (RootAppStoreEntryUi) -> Unit = {},
    onInstallClick: (RootAppStoreEntryUi) -> Unit = {},
    onOpenSourceClick: (RootAppStoreEntryUi) -> Unit = {},
    onOpenPlayClick: (RootAppStoreEntryUi) -> Unit = {},
    onRefreshClick: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF111827))
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            stringResource(R.string.root_app_store),
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            stringResource(R.string.root_apps_verified_from_the_source),
            color = Color(0xFF9CA3AF),
            fontSize = 14.sp
        )
        Spacer(modifier = Modifier.height(16.dp))

        RootAppStoreContent(
            accent = accent,
            entries = entries,
            onEntryClick = onEntryClick,
            onInstallClick = onInstallClick,
            onOpenSourceClick = onOpenSourceClick,
            onOpenPlayClick = onOpenPlayClick,
            onRefreshClick = onRefreshClick
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF111827)
@Composable
private fun RootAppStoreScreenPreview() {
    RootAppStoreScreen()
}

@Preview(showBackground = true, backgroundColor = 0xFF111827)
@Composable
private fun RootAppStoreDetailPreview() {
    Column(
        modifier = Modifier
            .background(Color(0xFF111827))
            .padding(16.dp)
    ) {
        RootAppStoreDetailPanel(
            entry = ROOT_APP_STORE_PREVIEW_ENTRIES[1]
        )
    }
}

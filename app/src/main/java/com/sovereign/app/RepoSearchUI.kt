package com.sovereign.app

import androidx.compose.ui.res.stringResource
// ─────────────────────────────────────────────────────────────────────────────
// Sovereign Root App Store — repo search UI (round 1.0.18).
//
// Sits BELOW the curated catalog inside RootAppStoreContent. The
// curated list is developer-pinned verification; this section searches
// the F-Droid and IzzyOnDroid repo indexes, and its wording keeps the
// levels separate: results are "hash verified against the repo
// index", the repo's own label names the repo, and nothing here ever
// claims the developer-pinned check the curated list performs.
// ─────────────────────────────────────────────────────────────────────────────

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.HttpURLConnection
import java.net.URL
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun repoBadgeColor(repoId: String): Color = when (repoId) {
    FDROID_REPO.id -> Color(0xFF60A5FA)
    IZZY_REPO.id -> Color(0xFFA78BFA)
    else -> Color(0xFF9CA3AF)
}

@Composable
private fun RepoSearchCard(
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
private fun RepoSearchBadge(text: String, color: Color) {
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

@Composable
private fun RepoSearchDetailRow(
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

/** Tiny in-memory icon cache — repo icons repeat across searches. */
private val repoIconBitmaps: MutableMap<String, Bitmap> =
    Collections.synchronizedMap(
        object : LinkedHashMap<String, Bitmap>(48, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, Bitmap>
            ): Boolean = size > 96
        }
    )

@Composable
private fun RepoAppIcon(url: String?, fallbackLetter: String) {
    var bitmap by remember(url) {
        mutableStateOf(url?.let { repoIconBitmaps[it] })
    }
    LaunchedEffect(url) {
        if (bitmap == null && url != null) {
            val fetched = withContext(Dispatchers.IO) {
                try {
                    val conn = (URL(url).openConnection() as HttpURLConnection)
                        .apply {
                            connectTimeout = 8000
                            readTimeout = 8000
                            setRequestProperty("User-Agent", "SovereignApp")
                        }
                    if (conn.responseCode != 200) {
                        conn.disconnect()
                        null
                    } else {
                        val bytes = conn.inputStream.readBytes()
                        conn.disconnect()
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                } catch (e: Exception) {
                    null
                }
            }
            if (fetched != null) {
                repoIconBitmaps[url] = fetched
                bitmap = fetched
            }
        }
    }
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF374151)),
        contentAlignment = Alignment.Center
    ) {
        val shown = bitmap
        if (shown != null) {
            Image(
                bitmap = shown.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                fallbackLetter,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

private fun repoKey(app: RepoApp): String = app.repoId + "|" + app.packageName

@Composable
private fun RepoAppRow(
    app: RepoApp,
    repo: RepoSource,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF111827))
            .clickable { onClick() }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RepoAppIcon(
            url = app.iconUrl,
            fallbackLetter = app.name.trim().firstOrNull()?.uppercase() ?: "?"
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    app.name,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(8.dp))
                RepoSearchBadge(
                    text = repo.displayName,
                    color = repoBadgeColor(repo.id)
                )
            }
            Text(
                "v${app.version.versionName} · ${repo.displayName}",
                color = Color(0xFF9CA3AF),
                fontSize = 12.sp
            )
            if (app.summary.isNotBlank()) {
                Text(
                    app.summary,
                    color = Color(0xFFD1D5DB),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    maxLines = 2
                )
            }
            Text(
                app.packageName,
                color = Color(0xFF6B7280),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
fun RepoSearchSection(accent: Color = Color(0xFFF97316)) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var catalogs by remember { mutableStateOf<Map<String, RepoCatalog>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var failedRepos by remember { mutableStateOf<Set<String>>(emptySet()) }
    var query by remember { mutableStateOf("") }
    var selectedKey by remember { mutableStateOf<String?>(null) }
    var certsByKey by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var installingKey by remember { mutableStateOf<String?>(null) }
    var progressByKey by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var installTick by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        val loaded = mutableMapOf<String, RepoCatalog>()
        for (repo in REPO_SOURCES) {
            RepoSearchClient.loadCached(context, repo)?.let {
                loaded[repo.id] = it
            }
        }
        catalogs = loaded
        loading = false
        for (repo in REPO_SOURCES) {
            if (repo.id !in loaded) {
                val fresh = RepoSearchClient.refresh(context, repo)
                if (fresh != null) {
                    catalogs = catalogs + (repo.id to fresh)
                } else {
                    failedRepos = failedRepos + repo.id
                }
            }
        }
    }

    val allApps = remember(catalogs) {
        REPO_SOURCES.flatMap { repo -> catalogs[repo.id]?.apps ?: emptyList() }
    }
    val results = remember(allApps, query) { searchRepoApps(allApps, query) }
    val selected = remember(allApps, selectedKey) {
        allApps.firstOrNull { repoKey(it) == selectedKey }
    }

    fun refreshAll() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            var anyFailed = false
            for (repo in REPO_SOURCES) {
                val fresh = RepoSearchClient.refresh(context, repo)
                if (fresh != null) {
                    catalogs = catalogs + (repo.id to fresh)
                    failedRepos = failedRepos - repo.id
                } else {
                    anyFailed = true
                    if (repo.id !in catalogs) {
                        failedRepos = failedRepos + repo.id
                    }
                }
            }
            refreshing = false
            if (anyFailed) {
                Toast.makeText(
                    context,
                    context.getString(R.string.one_of_the_repo_indexes_could_not_be_downloaded),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        RepoSearchCard(title = tr(R.string.rsui_search_the_big_repos), accent = accent) {
            Text(
                stringResource(R.string.the_list_above_is_hand_verified_against_each_dev),
                color = Color(0xFFD1D5DB),
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            val dateLocale = LocalContext.current.resources.configuration.locales[0]
            for (repo in REPO_SOURCES) {
                val catalog = catalogs[repo.id]
                val status = when {
                    catalog != null -> {
                        val whenText = SimpleDateFormat(
                            DateFormat.getBestDateTimePattern(dateLocale, "MMMdjmm"), dateLocale
                        ).format(Date(catalog.fetchedAtMillis))
                        tr(R.string.rsui_apps_updated, repo.displayName, catalog.apps.size, whenText)
                    }
                    repo.id in failedRepos ->
                        tr(R.string.rsui_could_not_download_its_index_yet, repo.displayName)
                    loading || refreshing ->
                        tr(R.string.rsui_downloading_index, repo.displayName)
                    else -> tr(R.string.rsui_not_downloaded_yet, repo.displayName)
                }
                Text(status, color = Color(0xFF9CA3AF), fontSize = 12.sp)
                Spacer(modifier = Modifier.height(2.dp))
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Text(
                    if (refreshing) tr(R.string.sl_refreshing) else tr(R.string.rsui_refresh_indexes),
                    color = accent,
                    fontSize = 13.sp,
                    modifier = Modifier.clickable { refreshAll() }
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = {
                Text(
                    stringResource(R.string.search_f_droid_izzyondroid),
                    color = Color.Gray,
                    fontSize = 13.sp
                )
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

        // January egg door (Year One): the store search is judged by the
        // worker once the hunter has knocked somewhere else first.
        JanuaryYearOneEgg(query)

        Spacer(modifier = Modifier.height(12.dp))

        when {
            allApps.isEmpty() && loading -> {
                Text(
                    stringResource(R.string.downloading_the_repo_indexes),
                    color = Color(0xFF9CA3AF),
                    fontSize = 13.sp
                )
            }
            allApps.isEmpty() -> {
                Text(
                    stringResource(R.string.no_repo_index_on_the_device_yet_check_your_conne),
                    color = Color(0xFF9CA3AF),
                    fontSize = 13.sp
                )
            }
            query.isBlank() -> {
                Text(
                    stringResource(R.string.fmt_type_to_search_apps, allApps.size),
                    color = Color(0xFF9CA3AF),
                    fontSize = 13.sp
                )
            }
            results.isEmpty() -> {
                Text(
                    stringResource(R.string.no_apps_in_f_droid_or_izzyondroid_match_that_sea),
                    color = Color(0xFF9CA3AF),
                    fontSize = 13.sp
                )
            }
            else -> {
                if (results.size >= 60) {
                    Text(
                        stringResource(R.string.showing_the_first_60_matches_keep_typing_to_narr),
                        color = Color(0xFF9CA3AF),
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                results.forEach { app ->
                    val repo = repoSourceById(app.repoId) ?: FDROID_REPO
                    RepoAppRow(
                        app = app,
                        repo = repo,
                        onClick = { selectedKey = repoKey(app) }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
        }

        selected?.let { app ->
            val repo = repoSourceById(app.repoId) ?: FDROID_REPO
            val key = repoKey(app)
            val installedVersion = remember(key, installTick) {
                RootAppInstaller.installedVersionName(context, app.packageName)
            }
            val isInstalling = installingKey == key
            val progress = progressByKey[key]

            Spacer(modifier = Modifier.height(14.dp))
            RepoSearchCard(title = app.name, accent = accent) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RepoSearchBadge(
                        text = repo.displayName,
                        color = repoBadgeColor(repo.id)
                    )
                    Text(
                        stringResource(R.string.close),
                        color = accent,
                        fontSize = 13.sp,
                        modifier = Modifier.clickable { selectedKey = null }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                if (app.summary.isNotBlank()) {
                    Text(
                        app.summary,
                        color = Color(0xFFD1D5DB),
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }

                RepoSearchDetailRow(tr(R.string.rasu_package), app.packageName, monospace = true)
                RepoSearchDetailRow(
                    tr(R.string.lbl_version),
                    "v${app.version.versionName} (${app.version.versionCode})"
                )
                RepoSearchDetailRow(tr(R.string.rsui_repository), repo.displayName)
                RepoSearchDetailRow(tr(R.string.rsui_verification), repo.verificationLabel)
                RepoSearchDetailRow(
                    tr(R.string.rsui_sha_256_from_the_index, repo.displayName),
                    app.version.sha256,
                    monospace = true
                )
                RepoSearchDetailRow(
                    tr(R.string.rasu_signing_certificate),
                    certsByKey[key]
                        ?: tr(R.string.rsui_read_from_the_downloaded_apk_during),
                    monospace = certsByKey.containsKey(key)
                )
                if (installedVersion != null) {
                    RepoSearchDetailRow(tr(R.string.sv_installed), "v$installedVersion")
                }

                Button(
                    onClick = {
                        if (isInstalling) return@Button
                        installingKey = key
                        progressByKey = progressByKey + (key to 0)
                        scope.launch {
                            val result = RootAppInstaller.installRepoApp(
                                context,
                                app.toInstallRequest(repo)
                            ) { percent ->
                                progressByKey = progressByKey + (key to percent)
                            }
                            installingKey = null
                            result.certSha256?.let { cert ->
                                certsByKey = certsByKey + (key to cert)
                            }
                            installTick++
                            Toast.makeText(
                                context,
                                result.message,
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    },
                    enabled = !isInstalling &&
                        installedVersion != app.version.versionName,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        contentColor = Color.White,
                        disabledContainerColor = Color(0xFF374151),
                        disabledContentColor = Color(0xFF9CA3AF)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        when {
                            isInstalling ->
                                "Installing… ${progress ?: 0}%"
                            installedVersion == app.version.versionName ->
                                "Installed"
                            installedVersion != null -> tr(R.string.rasu2_update)
                            else -> tr(R.string.ff_install)
                        },
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

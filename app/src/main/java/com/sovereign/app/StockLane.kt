package com.sovereign.app

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement

import androidx.compose.ui.res.stringResource
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Stock-lane round (Dec 8, 2026): four features that need no root —
// Sideload Update Watch, Notification Journal, Privacy Diary, and the
// Mic & Camera Log. They ride stock Android APIs plus the shell lane
// Sovereign already has, which is the side of the fence the root
// managers never build for.

// ---------------------------------------------------------------------
// Shared helpers
// ---------------------------------------------------------------------

private fun stockLaneAppLabel(context: Context, packageName: String): String = try {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
} catch (e: Exception) {
    packageName
}

private fun stockLaneTimeText(timeMs: Long): String =
    localDateFormat("MMMdjmm").format(Date(timeMs))

/** Keep only the newest [cap] entries of a newest-first list. */
fun <T> capNewestFirst(list: List<T>, cap: Int): List<T> =
    if (list.size <= cap) list else list.take(cap)

// ---------------------------------------------------------------------
// Feature 1 — Sideload Update Watch
// ---------------------------------------------------------------------

/**
 * Normalize a user-typed repo reference to "owner/repo". Accepts the
 * bare slug or a github.com URL (with or without scheme / .git).
 * Returns null for anything that is not exactly owner/repo.
 */
fun parseRepoSlug(input: String): String? {
    var s = input.trim()
    if (s.isEmpty()) return null
    s = s.removePrefix("https://").removePrefix("http://").removePrefix("www.")
    if (s.startsWith("github.com/")) s = s.removePrefix("github.com/")
    s = s.trim().trim('/')
    if (s.endsWith(".git")) s = s.removeSuffix(".git")
    val parts = s.split('/').filter { it.isNotEmpty() }
    if (parts.size != 2) return null
    val slugPart = Regex("^[A-Za-z0-9_.-]+$")
    if (!slugPart.matches(parts[0]) || !slugPart.matches(parts[1])) return null
    return "${parts[0]}/${parts[1]}"
}

fun normalizeVersionTag(version: String): String =
    version.trim().removePrefix("v").removePrefix("V").trim()

/**
 * True when the installed version and the latest tag disagree after
 * normalization. Deliberately a plain string comparison: version
 * formats vary too much across projects to promise an ordering, so
 * the UI words it as "different version available".
 */
fun versionsDiffer(installed: String, latestTag: String): Boolean {
    val a = normalizeVersionTag(installed)
    val b = normalizeVersionTag(latestTag)
    if (a.isEmpty() || b.isEmpty()) return false
    return a != b
}

data class SideloadLink(val packageName: String, val repo: String)

data class LatestRelease(val tag: String, val pageUrl: String)

private const val SIDELOAD_PREFS_KEY = "sideload_links"

fun loadSideloadLinks(context: Context): List<SideloadLink> {
    val raw = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        .getString(SIDELOAD_PREFS_KEY, null) ?: return emptyList()
    return try {
        val arr = JSONArray(raw)
        val out = mutableListOf<SideloadLink>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val pkg = obj.optString("pkg")
            val repo = obj.optString("repo")
            if (pkg.isNotBlank() && repo.isNotBlank()) out += SideloadLink(pkg, repo)
        }
        out
    } catch (e: Exception) {
        emptyList()
    }
}

fun saveSideloadLinks(context: Context, links: List<SideloadLink>) {
    try {
        val arr = JSONArray()
        links.forEach { link ->
            arr.put(JSONObject().put("pkg", link.packageName).put("repo", link.repo))
        }
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            .edit().putString(SIDELOAD_PREFS_KEY, arr.toString()).apply()
    } catch (e: Exception) { }
}

private suspend fun fetchLatestRelease(repo: String): LatestRelease? = withContext(Dispatchers.IO) {
    fun getJson(url: String): JSONObject? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "Sovereign")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        if (conn.responseCode != 200) {
            conn.disconnect()
            null
        } else {
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            conn.disconnect()
            json
        }
    } catch (e: Exception) {
        null
    }
    // Primary: the latest published release.
    getJson("https://api.github.com/repos/$repo/releases/latest")?.let { json ->
        val tag = json.optString("tag_name")
        val page = json.optString("html_url")
        if (tag.isNotBlank()) return@withContext LatestRelease(tag, page)
    }
    // Fallback: some projects tag without cutting releases.
    try {
        val conn = URL("https://api.github.com/repos/$repo/tags").openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "Sovereign")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        if (conn.responseCode == 200) {
            val arr = JSONArray(conn.inputStream.bufferedReader().readText())
            conn.disconnect()
            if (arr.length() > 0) {
                val tag = arr.optJSONObject(0)?.optString("name").orEmpty()
                if (tag.isNotBlank()) {
                    return@withContext LatestRelease(tag, "https://github.com/$repo/releases/tag/$tag")
                }
            }
        } else {
            conn.disconnect()
        }
    } catch (e: Exception) { }
    null
}

private data class SideloadRow(
    val link: SideloadLink,
    val label: String,
    val installedVersion: String?,
    val latest: LatestRelease?,
    val checked: Boolean,
    val checkFailed: Boolean
)

@Composable
fun SideloadUpdateWatchCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var links by remember { mutableStateOf<List<SideloadLink>>(emptyList()) }
    var rows by remember { mutableStateOf<List<SideloadRow>>(emptyList()) }
    var refreshing by remember { mutableStateOf(false) }
    var pkgInput by remember { mutableStateOf("") }
    var repoInput by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf<String?>(null) }

    fun rebuildRows(current: List<SideloadLink>, keepResults: Boolean) {
        val previous = if (keepResults) rows.associateBy { it.link } else emptyMap()
        rows = current.map { link ->
            previous[link] ?: SideloadRow(
                link = link,
                label = stockLaneAppLabel(context, link.packageName),
                installedVersion = try {
                    context.packageManager.getPackageInfo(link.packageName, 0).versionName
                } catch (e: Exception) {
                    null
                },
                latest = null,
                checked = false,
                checkFailed = false
            )
        }
    }

    fun refreshAll() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val updated = rows.map { row ->
                val latest = fetchLatestRelease(row.link.repo)
                row.copy(latest = latest, checked = true, checkFailed = latest == null)
            }
            rows = updated
            refreshing = false
        }
    }

    LaunchedEffect(Unit) {
        links = loadSideloadLinks(context)
        rebuildRows(links, keepResults = false)
        refreshAll()
    }

    InfoCard(stringResource(R.string.lbl_sideload_update_watch)) {
        Text(
            text = stringResource(R.string.apps_installed_outside_the_play_store_never_anno),
            color = Color.Gray,
            fontSize = 14.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (rows.isEmpty()) {
            Text(stringResource(R.string.no_apps_linked_yet), color = Color.Gray, fontSize = 14.sp)
        }
        rows.forEach { row ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(row.label, color = Color(0xFFD1D5DB), fontSize = 15.sp)
            Text(
                text = "${row.link.packageName} · ${row.link.repo}",
                color = Color.Gray,
                fontSize = 12.sp
            )
            val stateText = when {
                row.installedVersion == null -> tr(R.string.auto_not_installed_on_this_phone)
                row.checkFailed -> tr(R.string.sl_installed_latest_release_check_failed, row.installedVersion)
                !row.checked -> tr(R.string.sl_installed_not_checked_yet, row.installedVersion)
                row.latest == null -> tr(R.string.auto_installed, row.installedVersion)
                versionsDiffer(row.installedVersion, row.latest.tag) ->
                    tr(R.string.sl_installed_latest_different_version_available, row.installedVersion, row.latest.tag)
                else -> tr(R.string.sl_installed_latest_up_to_date, row.installedVersion, row.latest.tag)
            }
            Text(stateText, color = Color.Gray, fontSize = 13.sp)
            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.latest?.let { latest ->
                    TextButton(onClick = {
                        try {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(latest.pageUrl))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (e: Exception) { }
                    }) {
                        Text(stringResource(R.string.release_page), color = sovereignAccent)
                    }
                }
                TextButton(onClick = {
                    links = links.filterNot { it == row.link }
                    saveSideloadLinks(context, links)
                    rebuildRows(links, keepResults = true)
                }) {
                    Text(stringResource(R.string.remove), color = sovereignAccent)
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = pkgInput,
            onValueChange = { pkgInput = it },
            label = { Text(stringResource(R.string.app_package_name_e_g_com_example_app)) },
            singleLine = true
        )
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = repoInput,
            modifier = Modifier.fillMaxWidth(),
            onValueChange = { repoInput = it },
            label = { Text(stringResource(R.string.github_repo_owner_repo_or_url)) },
            singleLine = true
        )
        formError?.let { error ->
            Text(error, color = Color(0xFFF87171), fontSize = 13.sp)
        }
        FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val pkg = pkgInput.trim()
                val repo = parseRepoSlug(repoInput)
                val installed = pkg.isNotBlank() && try {
                    context.packageManager.getPackageInfo(pkg, 0); true
                } catch (e: Exception) {
                    false
                }
                when {
                    pkg.isBlank() -> formError = tr(R.string.sl_enter_the_app_s_package_name)
                    repo == null -> formError = "That repo doesn't parse — use owner/repo or a github.com link."
                    !installed -> formError = tr(R.string.sl_that_app_isn_t_installed_on)
                    links.any { it.packageName == pkg } -> formError = tr(R.string.auto_that_app_is_already_linked)
                    else -> {
                        links = links + SideloadLink(pkg, repo)
                        saveSideloadLinks(context, links)
                        rebuildRows(links, keepResults = true)
                        pkgInput = ""
                        repoInput = ""
                        formError = null
                        refreshAll()
                    }
                }
            }) {
                Text(stringResource(R.string.link_app))
            }
            TextButton(onClick = { refreshAll() }) {
                Text(if (refreshing) tr(R.string.sl_refreshing) else tr(R.string.refresh), color = sovereignAccent)
            }
        }
    }
}

// ---------------------------------------------------------------------
// Feature 2 — Notification Journal
// ---------------------------------------------------------------------

data class JournalEntry(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val timeMs: Long
)

private const val JOURNAL_CAP = 200
private const val JOURNAL_FILE = "notification_journal.json"

object NotificationJournalStore {
    private val lock = Any()

    fun load(context: Context): List<JournalEntry> = synchronized(lock) {
        try {
            val file = File(context.filesDir, JOURNAL_FILE)
            if (!file.exists()) return emptyList()
            val arr = JSONArray(file.readText())
            val out = mutableListOf<JournalEntry>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                out += JournalEntry(
                    packageName = obj.optString("pkg"),
                    appLabel = obj.optString("label"),
                    title = obj.optString("title"),
                    timeMs = obj.optLong("time")
                )
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun add(context: Context, entry: JournalEntry) {
        synchronized(lock) {
            try {
                val updated = capNewestFirst(listOf(entry) + loadLocked(context), JOURNAL_CAP)
                writeLocked(context, updated)
            } catch (e: Exception) { }
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            try {
                File(context.filesDir, JOURNAL_FILE).delete()
            } catch (e: Exception) { }
        }
    }

    private fun loadLocked(context: Context): List<JournalEntry> {
        val file = File(context.filesDir, JOURNAL_FILE)
        if (!file.exists()) return emptyList()
        val arr = JSONArray(file.readText())
        val out = mutableListOf<JournalEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out += JournalEntry(
                packageName = obj.optString("pkg"),
                appLabel = obj.optString("label"),
                title = obj.optString("title"),
                timeMs = obj.optLong("time")
            )
        }
        return out
    }

    private fun writeLocked(context: Context, entries: List<JournalEntry>) {
        val arr = JSONArray()
        entries.forEach { entry ->
            arr.put(
                JSONObject()
                    .put("pkg", entry.packageName)
                    .put("label", entry.appLabel)
                    .put("title", entry.title)
                    .put("time", entry.timeMs)
            )
        }
        File(context.filesDir, JOURNAL_FILE).writeText(arr.toString())
    }
}

/**
 * Keeps the on-device Notification Journal. Only the notification's
 * title, the posting app, and the time are recorded — never the body
 * text — and the journal never leaves the phone.
 */
class SovereignNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        try {
            val title = posted.notification?.extras
                ?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                ?.takeIf { it.isNotBlank() } ?: return
            val time = if (posted.postTime > 0) posted.postTime else System.currentTimeMillis()
            NotificationJournalStore.add(
                this,
                JournalEntry(
                    packageName = posted.packageName,
                    appLabel = stockLaneAppLabel(this, posted.packageName),
                    title = title,
                    timeMs = time
                )
            )
        } catch (e: Exception) { }
    }
}

@Composable
fun NotificationJournalCard() {
    val context = LocalContext.current
    var accessGranted by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<JournalEntry>>(emptyList()) }
    var expanded by remember { mutableStateOf(false) }

    fun reload() {
        accessGranted = NotificationManagerCompat.getEnabledListenerPackages(context)
            .contains(context.packageName)
        entries = NotificationJournalStore.load(context)
    }

    LaunchedEffect(Unit) { reload() }

    InfoCard(stringResource(R.string.lbl_notification_journal)) {
        if (!accessGranted) {
            Text(
                text = stringResource(R.string.sovereign_can_keep_a_private_on_device_journal_o),
                color = Color.Gray,
                fontSize = 14.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Exception) { }
                }) {
                    Text(stringResource(R.string.grant_notification_access_2))
                }
                TextButton(onClick = { reload() }) {
                    Text(stringResource(R.string.recheck), color = sovereignAccent)
                }
            }
        } else {
            Text(
                text = stringResource(R.string.fmt_ondevice_only, JOURNAL_CAP),
                color = Color.Gray,
                fontSize = 14.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    expanded = !expanded
                    if (expanded) reload()
                }) {
                    Text(if (expanded) tr(R.string.vu_hide) else tr(R.string.sl_show, entries.size), color = sovereignAccent)
                }
                TextButton(onClick = { reload() }) {
                    Text(stringResource(R.string.refresh), color = sovereignAccent)
                }
                TextButton(onClick = {
                    NotificationJournalStore.clear(context)
                    entries = emptyList()
                    Toast.makeText(context, context.getString(R.string.journal_cleared), Toast.LENGTH_SHORT).show()
                }) {
                    Text(stringResource(R.string.clear), color = sovereignAccent)
                }
            }
            if (expanded) {
                if (entries.isEmpty()) {
                    Text(stringResource(R.string.nothing_journaled_yet), color = Color.Gray, fontSize = 14.sp)
                }
                entries.take(50).forEach { entry ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(entry.title, color = Color(0xFFD1D5DB), fontSize = 14.sp)
                    Text(
                        text = "${entry.appLabel} · ${stockLaneTimeText(entry.timeMs)}",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
                if (entries.size > 50) {
                    Text(stringResource(R.string.fmt_and_n_more_journal, entries.size - 50), color = Color.Gray, fontSize = 12.sp)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------
// Feature 3 — Privacy Diary
// ---------------------------------------------------------------------

data class PkgSnapshot(
    val packageName: String,
    val label: String,
    val versionCode: Long,
    val permissions: Set<String>
)

data class DiaryEntry(val timeMs: Long, val text: String)

fun shortPermissionName(permission: String): String {
    val words = permission.substringAfterLast('.').lowercase().split('_')
        .filter { it.isNotEmpty() }
    if (words.isEmpty()) return permission
    return words.joinToString(" ").replaceFirstChar { it.uppercase() }
}

/**
 * Pure snapshot diff: what changed between the previous snapshot and
 * the current one, in plain diary language. Permission changes are
 * reported per permission so "when did this app get my location?"
 * always has an answer.
 */
fun diffSnapshots(
    old: Map<String, PkgSnapshot>,
    new: Map<String, PkgSnapshot>,
    nowMs: Long
): List<DiaryEntry> {
    val out = mutableListOf<DiaryEntry>()
    for ((pkg, current) in new) {
        val previous = old[pkg]
        if (previous == null) {
            out += DiaryEntry(nowMs, "${current.label} installed")
        } else {
            if (current.versionCode != previous.versionCode) {
                out += DiaryEntry(nowMs, "${current.label} updated")
            }
            (current.permissions - previous.permissions).sorted().forEach { perm ->
                out += DiaryEntry(nowMs, "${current.label} gained ${shortPermissionName(perm)}")
            }
            (previous.permissions - current.permissions).sorted().forEach { perm ->
                out += DiaryEntry(nowMs, "${current.label} lost ${shortPermissionName(perm)}")
            }
        }
    }
    for ((pkg, previous) in old) {
        if (pkg !in new) {
            out += DiaryEntry(nowMs, "${previous.label} removed")
        }
    }
    return out
}

/** Runtime (dangerous) permissions the diary tracks grants for. */
val DIARY_DANGEROUS_PERMISSIONS: Set<String> = setOf(
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.ACCESS_BACKGROUND_LOCATION",
    "android.permission.ACCESS_MEDIA_LOCATION",
    "android.permission.CAMERA",
    "android.permission.RECORD_AUDIO",
    "android.permission.READ_CONTACTS",
    "android.permission.WRITE_CONTACTS",
    "android.permission.READ_CALL_LOG",
    "android.permission.WRITE_CALL_LOG",
    "android.permission.READ_PHONE_STATE",
    "android.permission.READ_PHONE_NUMBERS",
    "android.permission.CALL_PHONE",
    "android.permission.ANSWER_PHONE_CALLS",
    "android.permission.USE_SIP",
    "android.permission.SEND_SMS",
    "android.permission.RECEIVE_SMS",
    "android.permission.READ_SMS",
    "android.permission.RECEIVE_MMS",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.READ_MEDIA_IMAGES",
    "android.permission.READ_MEDIA_VIDEO",
    "android.permission.READ_MEDIA_AUDIO",
    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
    "android.permission.READ_CALENDAR",
    "android.permission.WRITE_CALENDAR",
    "android.permission.BODY_SENSORS",
    "android.permission.BODY_SENSORS_BACKGROUND",
    "android.permission.ACTIVITY_RECOGNITION",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.BLUETOOTH_SCAN",
    "android.permission.BLUETOOTH_ADVERTISE",
    "android.permission.NEARBY_WIFI_DEVICES",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.ACCEPT_HANDOVER",
    "android.permission.PROCESS_OUTGOING_CALLS"
)

private const val DIARY_SNAPSHOT_FILE = "privacy_diary_snapshot.json"
private const val DIARY_ENTRIES_FILE = "privacy_diary_entries.json"
private const val DIARY_CAP = 500
private const val DIARY_THROTTLE_MS = 60L * 60L * 1000L

private fun capturePackageSnapshot(context: Context): Map<String, PkgSnapshot> {
    val pm = context.packageManager
    val result = LinkedHashMap<String, PkgSnapshot>()
    val packages = try {
        pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
    } catch (e: Exception) {
        return result
    }
    for (info in packages) {
        try {
            val pkg = info.packageName ?: continue
            val granted = mutableSetOf<String>()
            val requested = info.requestedPermissions
            val flags = info.requestedPermissionsFlags
            if (requested != null && flags != null) {
                for (i in requested.indices) {
                    val isGranted = i < flags.size &&
                        (flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                    if (isGranted && requested[i] in DIARY_DANGEROUS_PERMISSIONS) {
                        granted += requested[i]
                    }
                }
            }
            val label = info.applicationInfo?.let { appInfo ->
                try {
                    pm.getApplicationLabel(appInfo).toString()
                } catch (e: Exception) {
                    pkg
                }
            } ?: pkg
            val versionCode = if (Build.VERSION.SDK_INT >= 28) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            result[pkg] = PkgSnapshot(pkg, label, versionCode, granted)
        } catch (e: Exception) { }
    }
    return result
}

private fun loadDiarySnapshot(context: Context): Map<String, PkgSnapshot>? {
    return try {
        val file = File(context.filesDir, DIARY_SNAPSHOT_FILE)
        if (!file.exists()) return null
        val root = JSONObject(file.readText())
        val out = LinkedHashMap<String, PkgSnapshot>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val pkg = keys.next()
            val obj = root.optJSONObject(pkg) ?: continue
            val perms = mutableSetOf<String>()
            val arr = obj.optJSONArray("perms")
            if (arr != null) {
                for (i in 0 until arr.length()) perms += arr.optString(i)
            }
            out[pkg] = PkgSnapshot(pkg, obj.optString("label", pkg), obj.optLong("vc"), perms)
        }
        out
    } catch (e: Exception) {
        null
    }
}

private fun saveDiarySnapshot(context: Context, snapshot: Map<String, PkgSnapshot>) {
    try {
        val root = JSONObject()
        snapshot.forEach { (pkg, snap) ->
            val arr = JSONArray()
            snap.permissions.forEach { arr.put(it) }
            root.put(pkg, JSONObject().put("label", snap.label).put("vc", snap.versionCode).put("perms", arr))
        }
        File(context.filesDir, DIARY_SNAPSHOT_FILE).writeText(root.toString())
    } catch (e: Exception) { }
}

private fun loadDiaryEntries(context: Context): List<DiaryEntry> {
    return try {
        val file = File(context.filesDir, DIARY_ENTRIES_FILE)
        if (!file.exists()) return emptyList()
        val arr = JSONArray(file.readText())
        val out = mutableListOf<DiaryEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out += DiaryEntry(obj.optLong("time"), obj.optString("text"))
        }
        out
    } catch (e: Exception) {
        emptyList()
    }
}

private fun saveDiaryEntries(context: Context, entries: List<DiaryEntry>) {
    try {
        val arr = JSONArray()
        capNewestFirst(entries, DIARY_CAP).forEach { entry ->
            arr.put(JSONObject().put("time", entry.timeMs).put("text", entry.text))
        }
        File(context.filesDir, DIARY_ENTRIES_FILE).writeText(arr.toString())
    } catch (e: Exception) { }
}

/**
 * Runs the snapshot diff when Home appears, throttled to once an hour.
 * The first ever run only records the baseline — existing apps are not
 * news. Returns true when a snapshot was taken.
 */
private suspend fun runPrivacyDiarySnapshot(context: Context): Boolean = withContext(Dispatchers.IO) {
    val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()
    val last = prefs.getLong("diary_last_snapshot_ms", 0L)
    if (now - last < DIARY_THROTTLE_MS) return@withContext false
    val current = capturePackageSnapshot(context)
    if (current.isEmpty()) return@withContext false
    val previous = loadDiarySnapshot(context)
    if (previous == null) {
        saveDiarySnapshot(context, current)
        prefs.edit().putLong("diary_last_snapshot_ms", now).putBoolean("diary_baseline_done", true).apply()
    } else {
        val fresh = diffSnapshots(previous, current, now)
        if (fresh.isNotEmpty()) {
            saveDiaryEntries(context, fresh + loadDiaryEntries(context))
        }
        saveDiarySnapshot(context, current)
        prefs.edit().putLong("diary_last_snapshot_ms", now).apply()
    }
    true
}

@Composable
fun PrivacyDiaryCard() {
    val context = LocalContext.current
    var entries by remember { mutableStateOf<List<DiaryEntry>>(emptyList()) }
    var baselineDone by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }

    fun reload() {
        entries = loadDiaryEntries(context)
        baselineDone = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            .getBoolean("diary_baseline_done", false)
    }

    LaunchedEffect(Unit) { reload() }

    InfoCard(stringResource(R.string.lbl_privacy_diary)) {
        Text(
            text = stringResource(R.string.a_timeline_of_app_installs_updates_removals_and),
            color = Color.Gray,
            fontSize = 14.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = {
                expanded = !expanded
                if (expanded) reload()
            }) {
                Text(if (expanded) tr(R.string.vu_hide) else tr(R.string.sl_show, entries.size), color = sovereignAccent)
            }
            TextButton(onClick = {
                saveDiaryEntries(context, emptyList())
                entries = emptyList()
                Toast.makeText(context, context.getString(R.string.diary_history_cleared), Toast.LENGTH_SHORT).show()
            }) {
                Text(stringResource(R.string.clear_history), color = sovereignAccent)
            }
        }
        if (expanded) {
            when {
                !baselineDone -> Text(
                    stringResource(R.string.the_diary_s_baseline_is_still_being_recorded_cha),
                    color = Color.Gray,
                    fontSize = 14.sp
                )
                entries.isEmpty() -> Text(
                    stringResource(R.string.no_changes_since_the_baseline_was_recorded_when),
                    color = Color.Gray,
                    fontSize = 14.sp
                )
                else -> {
                    entries.take(50).forEach { entry ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(entry.text, color = Color(0xFFD1D5DB), fontSize = 14.sp)
                        Text(stockLaneTimeText(entry.timeMs), color = Color.Gray, fontSize = 12.sp)
                    }
                    if (entries.size > 50) {
                        Text(stringResource(R.string.fmt_and_n_older_entries, entries.size - 50), color = Color.Gray, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------
// Feature 4 — Mic & Camera Log
// ---------------------------------------------------------------------

data class SensorUsageRow(
    val packageName: String,
    val sensor: String,
    val timeText: String,
    val sortKey: Long
)

private val APPOPS_PACKAGE_LINE = Regex("""Package\s+([A-Za-z0-9_.]+):""")
private val APPOPS_ISO_TIME = Regex("""(\d{4}-\d{2}-\d{2})[ T](\d{2}:\d{2}:\d{2})""")
private val APPOPS_REL_TIME = Regex("""\+((?:\d+d)?\s*(?:\d+h)?\s*(?:\d+m)?\s*(?:[\d.]+s)?)\s*ago""")

/**
 * Conservative appops parser: only emits a row when a package header
 * and an op line with a readable time are both present. Anything
 * unrecognized is skipped — the log shows less rather than inventing.
 */
fun parseAppOpsUsage(dump: String, opName: String, sensorLabel: String): List<SensorUsageRow> {
    val rows = mutableListOf<SensorUsageRow>()
    val seen = mutableSetOf<String>()
    var currentPackage: String? = null
    val lines = dump.lines()
    for (i in lines.indices) {
        val line = lines[i]
        APPOPS_PACKAGE_LINE.find(line)?.let { currentPackage = it.groupValues[1] }
        if (!line.contains(opName)) continue
        val pkg = currentPackage ?: continue
        var timeText: String? = null
        var sortKey = 0L
        // The timestamp may sit on the op line itself or the lines
        // right under it (the "Access:" detail lines).
        for (j in i..minOf(i + 2, lines.size - 1)) {
            val candidate = lines[j]
            val iso = APPOPS_ISO_TIME.find(candidate)
            if (iso != null) {
                timeText = "${iso.groupValues[1]} ${iso.groupValues[2]}"
                sortKey = try {
                    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(timeText)?.time ?: 0L
                } catch (e: Exception) {
                    0L
                }
                break
            }
            val rel = APPOPS_REL_TIME.find(candidate)
            if (rel != null && rel.groupValues[1].isNotBlank()) {
                timeText = rel.value.trim().removePrefix("+").trim()
                break
            }
        }
        val time = timeText ?: continue
        val key = "$pkg|$sensorLabel"
        if (key in seen) continue
        seen += key
        rows += SensorUsageRow(pkg, sensorLabel, time, sortKey)
    }
    return rows
}

private sealed interface SensorLogState {
    object Loading : SensorLogState
    object LaneUnavailable : SensorLogState
    object NoData : SensorLogState
    data class Rows(val rows: List<SensorUsageRow>) : SensorLogState
}

@Composable
fun MicCameraLogCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<SensorLogState>(SensorLogState.Loading) }

    fun load() {
        state = SensorLogState.Loading
        scope.launch {
            val cameraOut = try {
                RootShell.execute("dumpsys appops --op CAMERA")
            } catch (e: Exception) {
                "Error: ${e.message}"
            }
            val micOut = try {
                RootShell.execute("dumpsys appops --op RECORD_AUDIO")
            } catch (e: Exception) {
                "Error: ${e.message}"
            }
            val cameraFailed = cameraOut.isBlank() || cameraOut.startsWith("Error")
            val micFailed = micOut.isBlank() || micOut.startsWith("Error")
            state = when {
                cameraFailed && micFailed -> SensorLogState.LaneUnavailable
                else -> {
                    val rows = mutableListOf<SensorUsageRow>()
                    if (!cameraFailed) rows += parseAppOpsUsage(cameraOut, "CAMERA", tr(R.string.sl_camera))
                    if (!micFailed) rows += parseAppOpsUsage(micOut, "RECORD_AUDIO", tr(R.string.sl_microphone))
                    val sorted = rows.sortedByDescending { it.sortKey }
                    if (sorted.isEmpty()) SensorLogState.NoData else SensorLogState.Rows(sorted)
                }
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    InfoCard(stringResource(R.string.lbl_mic_camera_log)) {
        when (val current = state) {
            SensorLogState.Loading -> Text(stringResource(R.string.reading_sensor_history), color = Color.Gray, fontSize = 14.sp)
            SensorLogState.LaneUnavailable -> {
                Text(
                    text = stringResource(R.string.needs_the_sovereign_shell_lane_android_only_hand),
                    color = Color.Gray,
                    fontSize = 14.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = { load() }) { Text(stringResource(R.string.retry)) }
            }
            SensorLogState.NoData -> {
                Text(
                    text = stringResource(R.string.no_recent_camera_or_microphone_use_found_in_the),
                    color = Color.Gray,
                    fontSize = 14.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = { load() }) { Text(stringResource(R.string.refresh)) }
            }
            is SensorLogState.Rows -> {
                Text(
                    text = stringResource(R.string.most_recent_use_the_shell_reported_newest_first),
                    color = Color.Gray,
                    fontSize = 14.sp
                )
                current.rows.take(50).forEach { row ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "${stockLaneAppLabel(context, row.packageName)} — ${row.sensor}",
                        color = Color(0xFFD1D5DB),
                        fontSize = 14.sp
                    )
                    Text(
                        text = "${row.packageName} · ${row.timeText}",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = { load() }) { Text(stringResource(R.string.refresh)) }
            }
        }
    }
}

// ---------------------------------------------------------------------
// Section entry point — rendered at the foot of the Device Report card
// on both Home variants, plus the hourly Privacy Diary snapshot.
// ---------------------------------------------------------------------

@Composable
fun StockLaneCards() {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        runPrivacyDiarySnapshot(context)
    }
    SideloadUpdateWatchCard()
    NotificationJournalCard()
    PrivacyDiaryCard()
    MicCameraLogCard()
}

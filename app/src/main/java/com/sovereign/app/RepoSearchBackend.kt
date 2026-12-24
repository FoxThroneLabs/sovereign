package com.sovereign.app

// ─────────────────────────────────────────────────────────────────────────────
// Sovereign Root App Store — searchable repo indexes (round 1.0.18).
//
// The curated sovereign-apps catalog in RootAppStoreBackend.kt is a
// hand-verified list: every entry is pinned to the developer's own APK
// hash AND signing-certificate hash. This file adds SEARCH on top of
// it, backed by public F-Droid-format repository indexes (F-Droid and
// IzzyOnDroid). The trust level is different and the UI says so:
//
// - A repo result is verified against THAT REPO's index: the SHA-256
//   of the downloaded APK must equal the hash the repo published for
//   that exact file, or the install stops and the file is deleted.
// - The signing-certificate hash is computed from the downloaded APK
//   and shown in the detail panel, but it is NOT pinned in advance —
//   the repo vouches for the file, not the developer's key.
// - The two levels are never blurred in wording. Curated entries keep
//   "Verified from the source"; repo results carry their repo's name
//   and its own label.
//
// Index handling: index-v2.json is ~73 MB for F-Droid (~15 MB for
// IzzyOnDroid). It is NEVER loaded as one JSON tree — the parser walks
// it with a streaming tokener and keeps only a compact per-app model
// (name / package / summary / icon / current version). The compact
// model is cached on device with its fetch timestamp; the raw index
// is parsed from the network stream and discarded.
// ─────────────────────────────────────────────────────────────────────────────

import android.content.Context
import java.io.File
import java.io.Reader
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** One searchable F-Droid-format repository. */
data class RepoSource(
    val id: String,
    val displayName: String,
    val indexUrl: String,
    /** Base that index file paths ("/pkg_code.apk", icon paths) hang off. */
    val fileBaseUrl: String,
    /** The honest verification label shown for this repo's results. */
    val verificationLabel: String
) {
    fun fileUrl(path: String): String =
        if (path.startsWith("/")) fileBaseUrl + path else "$fileBaseUrl/$path"
}

val FDROID_REPO get() = RepoSource(
    id = "fdroid",
    displayName = "F-Droid",
    indexUrl = "https://f-droid.org/repo/index-v2.json",
    fileBaseUrl = "https://f-droid.org/repo",
    verificationLabel = tr(R.string.rs_f_droid_hash_verified_against_the)
)

val IZZY_REPO get() = RepoSource(
    id = "izzyondroid",
    displayName = "IzzyOnDroid",
    indexUrl = "https://apt.izzysoft.de/fdroid/repo/index-v2.json",
    fileBaseUrl = "https://apt.izzysoft.de/fdroid/repo",
    verificationLabel = tr(R.string.rs_izzyondroid_hash_verified_against_the_repo)
)

/** Search order is also display order: F-Droid first, then IzzyOnDroid. */
val REPO_SOURCES: List<RepoSource> get() = listOf(FDROID_REPO, IZZY_REPO)

fun repoSourceById(id: String): RepoSource? = REPO_SOURCES.firstOrNull { it.id == id }

/** One published version of a repo app (only what install needs). */
data class RepoVersion(
    val versionCode: Long,
    val versionName: String,
    /** Index file path, e.g. "/org.adaway_61.apk". */
    val apkPath: String,
    val sha256: String
)

/** The compact, searchable model of one app in one repo. Carries only
 * the repo's current version — older versions are dropped at parse
 * time so the in-memory model stays small. */
data class RepoApp(
    val repoId: String,
    val packageName: String,
    val name: String,
    val summary: String,
    val iconUrl: String?,
    val version: RepoVersion
) {
    fun apkUrl(repo: RepoSource): String = repo.fileUrl(version.apkPath)

    fun toInstallRequest(repo: RepoSource): RepoInstallRequest =
        RepoInstallRequest(
            appName = name,
            packageName = packageName,
            repoId = repo.id,
            repoDisplayName = repo.displayName,
            verificationLabel = repo.verificationLabel,
            apkUrl = apkUrl(repo),
            sha256 = version.sha256,
            versionName = version.versionName,
            versionCode = version.versionCode
        )
}

/** Everything the installer needs for one repo result. */
data class RepoInstallRequest(
    val appName: String,
    val packageName: String,
    val repoId: String,
    val repoDisplayName: String,
    val verificationLabel: String,
    val apkUrl: String,
    val sha256: String,
    val versionName: String,
    val versionCode: Long
)

/** The repo's current version of an app: the highest versionCode the
 * index publishes — the same pick the F-Droid client makes. */
fun selectCurrentVersion(versions: List<RepoVersion>): RepoVersion? =
    versions.maxByOrNull { it.versionCode }

/** The whole verification contract for repo results, in one place:
 * the downloaded file's hash must equal the index hash. */
fun repoHashMatches(expected: String?, actual: String?): Boolean =
    !expected.isNullOrBlank() && !actual.isNullOrBlank() &&
        expected.equals(actual, ignoreCase = true)

/**
 * Ranked search over repo apps. Blank query matches nothing — the UI
 * shows a hint instead of thousands of rows. Ranking: name-prefix,
 * then name, then package, then summary matches; the input order
 * (F-Droid before IzzyOnDroid) breaks ties, and the same package in
 * both repos stays two results — they are never merged.
 */
fun searchRepoApps(
    apps: List<RepoApp>,
    query: String,
    limit: Int = 60
): List<RepoApp> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return emptyList()
    fun tier(app: RepoApp): Int = when {
        app.name.lowercase().startsWith(q) -> 0
        app.name.lowercase().contains(q) -> 1
        app.packageName.lowercase().contains(q) -> 2
        app.summary.lowercase().contains(q) -> 3
        else -> -1
    }
    return apps.mapNotNull { app ->
        val t = tier(app)
        if (t < 0) null else t to app
    }.sortedBy { it.first }
        .map { it.second }
        .take(limit)
}

object RepoIndexParser {

    /**
     * Stream-parse an index-v2 document into the compact model. Only
     * one package subtree is materialized at a time, so memory stays
     * flat no matter how large the index grows.
     *
     * The tokenizer is hand-rolled on purpose: Android's built-in
     * org.json only accepts whole Strings, which a 73 MB index can
     * never be, and the reference org.json's streaming tokener is not
     * part of the framework.
     */
    fun parse(reader: Reader, repo: RepoSource): List<RepoApp> {
        val cursor = JsonCursor(reader)
        val apps = mutableListOf<RepoApp>()
        cursor.expect('{')
        if (cursor.consumeIf('}')) return apps
        while (true) {
            val key = cursor.readString()
            cursor.expect(':')
            if (key == "packages") {
                parsePackages(cursor, repo, apps)
            } else {
                cursor.skipValue()
            }
            if (!cursor.afterMember()) return apps
        }
    }

    private fun parsePackages(
        cursor: JsonCursor,
        repo: RepoSource,
        out: MutableList<RepoApp>
    ) {
        cursor.expect('{')
        if (cursor.consumeIf('}')) return
        while (true) {
            val packageName = cursor.readString()
            cursor.expect(':')
            val pkgTree = cursor.readValue() as? Map<*, *>
            if (pkgTree != null) {
                buildApp(packageName, pkgTree, repo)?.let { out.add(it) }
            }
            if (!cursor.afterMember()) return
        }
    }

    private fun buildApp(
        packageName: String,
        pkg: Map<*, *>,
        repo: RepoSource
    ): RepoApp? {
        val metadata = pkg["metadata"] as? Map<*, *>
        val name = localizedText(metadata?.get("name") as? Map<*, *>)
            ?: packageName
        val summary = localizedText(metadata?.get("summary") as? Map<*, *>) ?: ""
        val iconPath = localizedIconPath(metadata?.get("icon") as? Map<*, *>)

        val versionsObj = pkg["versions"] as? Map<*, *> ?: return null
        val versions = mutableListOf<RepoVersion>()
        for ((_, v) in versionsObj) {
            val version = v as? Map<*, *> ?: continue
            val file = version["file"] as? Map<*, *> ?: continue
            val manifest = version["manifest"] as? Map<*, *> ?: continue
            val versionCode = (manifest["versionCode"] as? Number)
                ?.toLong() ?: -1
            val apkPath = file["name"] as? String ?: ""
            val sha = file["sha256"] as? String ?: ""
            if (versionCode < 0 || apkPath.isBlank() || sha.isBlank()) continue
            versions.add(
                RepoVersion(
                    versionCode = versionCode,
                    versionName = manifest["versionName"] as? String ?: "",
                    apkPath = apkPath,
                    sha256 = sha
                )
            )
        }
        val current = selectCurrentVersion(versions) ?: return null
        return RepoApp(
            repoId = repo.id,
            packageName = packageName,
            name = name,
            summary = summary,
            iconUrl = iconPath?.let { repo.fileUrl(it) },
            version = current
        )
    }

    /** Localized string maps: en-US first, then en, then any locale. */
    private fun localizedText(map: Map<*, *>?): String? {
        if (map == null) return null
        for (key in listOf("en-US", "en")) {
            val v = map[key] as? String
            if (!v.isNullOrBlank()) return v
        }
        for ((_, v) in map) {
            if (v is String && v.isNotBlank()) return v
        }
        return null
    }

    /** Icon maps are locale -> {name, sha256, size}; we need the name. */
    private fun localizedIconPath(map: Map<*, *>?): String? {
        if (map == null) return null
        fun nameOf(value: Any?): String? =
            (value as? Map<*, *>)?.get("name") as? String
        for (key in listOf("en-US", "en")) {
            nameOf(map[key])?.takeIf { it.isNotBlank() }?.let { return it }
        }
        for ((_, v) in map) {
            nameOf(v)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }
}

/**
 * Minimal pull tokenizer over a Reader — just enough JSON to walk a
 * repo index: objects, arrays, strings with escapes, numbers,
 * booleans, null. Values materialize as Map / List / String / Double
 * / Boolean / null, one subtree at a time.
 */
private class JsonCursor(private val reader: Reader) {
    private var pushed: Int = EMPTY

    private fun next(): Int {
        if (pushed != EMPTY) {
            val v = pushed
            pushed = EMPTY
            return v
        }
        return reader.read()
    }

    private fun peek(): Int {
        if (pushed == EMPTY) pushed = reader.read()
        return pushed
    }

    private fun skipWhitespace() {
        while (true) {
            when (peek()) {
                ' '.code, '\t'.code, '\n'.code, '\r'.code -> next()
                else -> return
            }
        }
    }

    fun expect(c: Char) {
        skipWhitespace()
        val got = next()
        if (got != c.code) {
            throw JSONException("Expected '$c' but found ${got.toChar()}")
        }
    }

    /** Consume [c] if it is the next non-whitespace char. */
    fun consumeIf(c: Char): Boolean {
        skipWhitespace()
        if (peek() == c.code) {
            next()
            return true
        }
        return false
    }

    /**
     * After a member value: returns true when a comma says another
     * member follows, false when the object closed.
     */
    fun afterMember(): Boolean {
        skipWhitespace()
        return when (next()) {
            ','.code -> true
            '}'.code -> false
            else -> throw JSONException("Expected ',' or '}' in object")
        }
    }

    fun readString(): String {
        skipWhitespace()
        if (next() != '"'.code) throw JSONException("Expected string")
        val sb = StringBuilder()
        while (true) {
            val c = next()
            when {
                c == -1 -> throw JSONException("Unterminated string")
                c == '"'.code -> return sb.toString()
                c == '\\'.code -> {
                    when (val e = next()) {
                        '"'.code -> sb.append('"')
                        '\\'.code -> sb.append('\\')
                        '/'.code -> sb.append('/')
                        'b'.code -> sb.append('\b')
                        'f'.code -> sb.append('\u000C')
                        'n'.code -> sb.append('\n')
                        'r'.code -> sb.append('\r')
                        't'.code -> sb.append('\t')
                        'u'.code -> {
                            var code = 0
                            repeat(4) {
                                val h = next()
                                if (h == -1) {
                                    throw JSONException("Bad unicode escape")
                                }
                                code = code * 16 + Character.digit(h.toChar(), 16)
                            }
                            sb.append(code.toChar())
                        }
                        else -> throw JSONException("Bad escape: ${e.toChar()}")
                    }
                }
                else -> sb.append(c.toChar())
            }
        }
    }

    fun readValue(): Any? {
        skipWhitespace()
        return when (peek()) {
            '{'.code -> readObject()
            '['.code -> readArray()
            '"'.code -> readString()
            't'.code, 'f'.code -> readLiteral() == "true"
            'n'.code -> {
                readLiteral()
                null
            }
            else -> readNumber()
        }
    }

    fun skipValue() {
        readValue()
    }

    private fun readObject(): Map<String, Any?> {
        expect('{')
        val map = LinkedHashMap<String, Any?>()
        if (consumeIf('}')) return map
        while (true) {
            val key = readString()
            expect(':')
            map[key] = readValue()
            if (!afterMember()) return map
        }
    }

    private fun readArray(): List<Any?> {
        expect('[')
        val list = mutableListOf<Any?>()
        if (consumeIf(']')) return list
        while (true) {
            list.add(readValue())
            skipWhitespace()
            when (next()) {
                ','.code -> continue
                ']'.code -> return list
                else -> throw JSONException("Expected ',' or ']' in array")
            }
        }
    }

    private fun readLiteral(): String {
        val sb = StringBuilder()
        while (true) {
            val c = peek()
            if (c in 'a'.code..'z'.code) {
                sb.append(next().toChar())
            } else {
                return sb.toString()
            }
        }
    }

    private fun readNumber(): Double {
        val sb = StringBuilder()
        while (true) {
            val c = peek()
            if (c == '-'.code || c == '+'.code || c == '.'.code ||
                c == 'e'.code || c == 'E'.code || c in '0'.code..'9'.code
            ) {
                sb.append(next().toChar())
            } else {
                break
            }
        }
        if (sb.isEmpty()) throw JSONException("Expected a value")
        return sb.toString().toDouble()
    }

    private companion object {
        const val EMPTY = -2
    }
}

/** A repo's parsed index plus when it was fetched. */
data class RepoCatalog(
    val repo: RepoSource,
    val fetchedAtMillis: Long,
    val apps: List<RepoApp>
)

object RepoSearchClient {

    private const val CACHE_DIR_NAME = "repo-search"

    private fun cacheFile(context: Context, repo: RepoSource): File {
        val dir = File(context.filesDir, CACHE_DIR_NAME)
        dir.mkdirs()
        return File(dir, repo.id + ".json")
    }

    /** The cached compact model, or null when this repo was never
     * fetched (or its cache is unreadable). */
    fun loadCached(context: Context, repo: RepoSource): RepoCatalog? {
        return try {
            val file = cacheFile(context, repo)
            if (!file.exists()) return null
            val root = JSONObject(file.readText())
            val fetchedAt = root.optLong("fetchedAt", 0)
            val array = root.optJSONArray("apps") ?: return null
            val apps = mutableListOf<RepoApp>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val version = RepoVersion(
                    versionCode = item.optLong("vc", -1),
                    versionName = item.optString("vn", ""),
                    apkPath = item.optString("apk", ""),
                    sha256 = item.optString("sha", "")
                )
                if (version.versionCode < 0 ||
                    version.apkPath.isBlank() || version.sha256.isBlank()
                ) {
                    continue
                }
                apps.add(
                    RepoApp(
                        repoId = repo.id,
                        packageName = item.optString("pkg", ""),
                        name = item.optString("name", ""),
                        summary = item.optString("summary", ""),
                        iconUrl = item.optString("icon", "")
                            .takeIf { it.isNotBlank() },
                        version = version
                    )
                )
            }
            if (apps.isEmpty()) null else RepoCatalog(repo, fetchedAt, apps)
        } catch (e: Exception) {
            null
        }
    }

    private fun saveCache(context: Context, catalog: RepoCatalog) {
        try {
            val array = JSONArray()
            for (app in catalog.apps) {
                array.put(
                    JSONObject()
                        .put("pkg", app.packageName)
                        .put("name", app.name)
                        .put("summary", app.summary)
                        .put("icon", app.iconUrl ?: "")
                        .put("vc", app.version.versionCode)
                        .put("vn", app.version.versionName)
                        .put("apk", app.version.apkPath)
                        .put("sha", app.version.sha256)
                )
            }
            val root = JSONObject()
                .put("fetchedAt", catalog.fetchedAtMillis)
                .put("apps", array)
            val file = cacheFile(context, catalog.repo)
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString())
                tmp.delete()
            }
        } catch (e: Exception) {
            // A failed cache write must not fail the refresh itself —
            // the in-memory catalog is already in hand.
        }
    }

    /**
     * Download and stream-parse the repo's index, then cache the
     * compact model. Returns null on any failure; the caller keeps
     * whatever cache it already had.
     */
    suspend fun refresh(context: Context, repo: RepoSource): RepoCatalog? =
        withContext(Dispatchers.IO) {
            try {
                val connection = (java.net.URL(repo.indexUrl)
                    .openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "SovereignApp")
                    setRequestProperty("Accept-Encoding", "gzip")
                    connectTimeout = 30000
                    readTimeout = 120000
                }
                if (connection.responseCode != 200) {
                    connection.disconnect()
                    return@withContext null
                }
                val raw = connection.inputStream
                val stream = if ("gzip".equals(
                        connection.contentEncoding, ignoreCase = true
                    )
                ) {
                    GZIPInputStream(raw)
                } else {
                    raw
                }
                val apps = java.io.BufferedReader(
                        java.io.InputStreamReader(stream, Charsets.UTF_8), 65536
                    ).use { reader -> RepoIndexParser.parse(reader, repo) }
                connection.disconnect()
                if (apps.isEmpty()) {
                    return@withContext null
                }
                val catalog = RepoCatalog(
                    repo = repo,
                    fetchedAtMillis = System.currentTimeMillis(),
                    apps = apps
                )
                saveCache(context, catalog)
                catalog
            } catch (e: Exception) {
                null
            }
        }
}

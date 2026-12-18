package com.sovereign.app

import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The egg-hunt engine's answer source — ENGINE ONLY, safe to publish.
 *
 * This holds no answers of its own. It reads them from [BetaHuntKeyData]
 * (the bundled key, present only in the official/private build) and can
 * replace them at runtime from the worker ([refreshFromWorker]). In the
 * open-source copy the bundled key is empty, so the engine starts with no
 * doors and fetches the live key from the worker — the hunt works for
 * everyone, but the solutions are never in the source.
 *
 * Typed secrets are compared by SHA-256, so neither this code, the bundled
 * key, nor the worker payload ever carries a typed answer in plaintext.
 */
object BetaHuntKey {

    @Volatile private var doors: List<BetaEggCandidate> = BetaHuntKeyData.bundledDoors
    @Volatile private var styles: Map<String, String> = BetaHuntKeyData.bundledScareStyles

    /** True once a non-empty key is loaded (bundled or fetched). */
    val isLoaded: Boolean get() = doors.isNotEmpty()

    fun candidates(): List<BetaEggCandidate> = doors

    fun scareStyles(): Map<String, String> = styles

    fun styleOf(id: String): String? = styles[id]

    /** Safe lookup: an unknown id yields an inert hollow door, never a crash. */
    fun byId(id: String): BetaEggCandidate =
        doors.firstOrNull { it.id == id } ?: BetaEggCandidate(id = id, title = id)

    fun forHeader(title: String): BetaEggCandidate? =
        doors.firstOrNull { it.headerTitle == title }

    /** Taps a door needs. 0 = inert (not a tap door, or key not loaded). */
    fun tapsFor(id: String): Int = doors.firstOrNull { it.id == id }?.taps ?: 0

    fun gestureFor(id: String): String? = doors.firstOrNull { it.id == id }?.gesture

    /**
     * True if [input], normalized by [normalizer], matches the door's secret.
     * False when the key is absent or the door has no typed secret.
     */
    fun matchesSecret(id: String, input: String, normalizer: (String) -> String): Boolean {
        val hash = doors.firstOrNull { it.id == id }?.secretHash ?: return false
        return sha256(normalizer(input)) == hash
    }

    fun normalizeWord(s: String): String = s.trim().lowercase()

    fun normalizePhrase(s: String): String =
        s.trim().lowercase().replace('-', ' ').replace(Regex("\\s+"), " ")

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /**
     * Fetch the live key from the worker and replace the in-memory key.
     * Used by open-source builds (empty bundled key) and available to the
     * official app for live updates. No-op on any network/parse failure, so
     * a bundled key is never clobbered by a bad fetch.
     */
    suspend fun refreshFromWorker(): Boolean = withContext(Dispatchers.IO) {
        try {
            val url = URL(GalleryStore.WORKER_BASE + "/hunt/manifest")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val parsed = parse(body)
            if (parsed.first.isNotEmpty()) {
                doors = parsed.first
                styles = parsed.second
                true
            } else false
        } catch (_: Exception) {
            false
        }
    }

    /** Parse a worker manifest into (doors, scareStyles). */
    internal fun parse(json: String): Pair<List<BetaEggCandidate>, Map<String, String>> {
        val root = JSONObject(json)
        val arr = root.optJSONArray("doors") ?: return emptyList<BetaEggCandidate>() to emptyMap()
        val out = ArrayList<BetaEggCandidate>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                BetaEggCandidate(
                    id = o.getString("id"),
                    title = o.optString("title", o.getString("id")),
                    correct = o.optBoolean("correct", false),
                    accent = o.optString("accent", "0xFFF97316").removePrefix("0x").toLong(16),
                    wrongLine = o.optString("wrongLine", "Hollow. The fox was here, the egg was not."),
                    headerTitle = if (o.isNull("headerTitle")) null else o.optString("headerTitle", "").ifEmpty { null },
                    taps = o.optInt("taps", 0),
                    gesture = if (o.isNull("gesture")) null else o.optString("gesture", "").ifEmpty { null },
                    secretHash = if (o.isNull("secretHash")) null else o.optString("secretHash", "").ifEmpty { null }
                )
            )
        }
        val styleObj = root.optJSONObject("scareStyles")
        val styleMap = HashMap<String, String>()
        if (styleObj != null) {
            for (k in styleObj.keys()) styleMap[k] = styleObj.getString(k)
        }
        return out to styleMap
    }
}

package com.sovereign.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.PublicKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Module revocation — the kill-list that stands behind module signing.
 *
 * Signing (ModuleSigning) proves a module is genuine: really
 * Sovereign's, untampered. Revocation answers the other question —
 * what happens when a genuine module turns out bad. Sovereign
 * publishes a signed revocation list next to the catalog
 * (revocations.json in the sovereign-modules repo, with a detached
 * signature in revocations.json.sig covering the exact list bytes,
 * same SHA256withRSA scheme and the same dedicated module key).
 *
 * An entry names one release — module id + version_code — with a
 * short reason and date. Keying on id + version_code is deliberate:
 * that pair is the release identity the catalog and module.prop
 * already carry. The zip bytes themselves are already pinned by the
 * per-module catalog signature, so a zip-hash key would only
 * duplicate that check and would need regenerating on any re-upload;
 * revocation means "this release is bad", and id + version_code says
 * exactly that.
 *
 * Trust rules, stated plainly:
 *  - A list is trusted ONLY after its signature verifies against
 *    the pinned module key. A tampered or wrongly-signed list is
 *    ignored in full — never partially applied.
 *  - The last VERIFIED list is cached on the device and used when
 *    the live fetch fails, so a revocation survives offline.
 *  - When no verified list exists (first run, offline, bad
 *    signature), NOTHING is treated as revoked and the app claims
 *    no check happened — Status.NOT_CHECKED, and every lookup
 *    returns null.
 *  - Revocation blocks new installs and warns loudly on installed
 *    copies. It never uninstalls or deletes anything: the choice
 *    stays the user's.
 *
 * The pure logic (parse / verify / lookup) is JVM-only and
 * unit-tested; the network + cache client sits below it.
 */
object ModuleRevocation {

    /** One revoked release: the catalog identity plus the public why. */
    data class Entry(
        val id: String,
        val versionCode: Long,
        val reason: String,
        val date: String
    )

    /** Where the entries in a [Status] came from. */
    enum class Source {
        /** Fetched just now and signature-verified. */
        LIVE,

        /** The on-device cache of the last verified list. */
        CACHED,

        /** No verified list available — nothing was checked. */
        NONE
    }

    data class Status(
        val entries: List<Entry>,
        val source: Source
    ) {
        /** True only when [entries] came out of a signature-verified list. */
        val verified: Boolean get() = source != Source.NONE

        /**
         * The revocation covering one release, or null. Always null
         * when the status is unverified — an unchecked list revokes
         * nothing and the UI must not pretend otherwise.
         */
        fun revocationFor(moduleId: String, versionCode: Long): Entry? =
            if (verified) find(entries, moduleId, versionCode) else null
    }

    /** The honest starting state: no list, no check, no revocations. */
    val NOT_CHECKED = Status(emptyList(), Source.NONE)

    /**
     * Parses a revocation list document. Returns null on anything
     * malformed — a broken list is ignored whole rather than
     * partially applied. An empty "revocations" array is a valid
     * list that revokes nothing.
     */
    fun parseEntries(jsonText: String): List<Entry>? {
        return try {
            val root = JSONObject(jsonText)
            val array = root.optJSONArray("revocations") ?: return null
            val out = mutableListOf<Entry>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: return null
                val id = item.optString("id", "").trim()
                if (id.isEmpty() || !item.has("version_code")) return null
                out.add(
                    Entry(
                        id = id,
                        versionCode = item.optLong("version_code", -1L),
                        reason = item.optString("reason", ""),
                        date = item.optString("date", "")
                    )
                )
            }
            out
        } catch (e: Exception) {
            null
        }
    }

    /** Builds the signing Info from a revocations.json.sig document; null when incomplete. */
    fun parseSignature(jsonText: String): ModuleSigning.Info? {
        return try {
            val root = JSONObject(jsonText)
            ModuleSigning.fromFields(
                root.optString("algorithm"),
                root.optString("value"),
                root.optString("signer")
            )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * True only when [info] names the pinned signer AND the
     * signature verifies over the exact list bytes. Delegates to
     * ModuleSigning.verify — the same check the catalog signatures
     * go through, key and all.
     */
    fun verifyList(
        listBytes: ByteArray,
        info: ModuleSigning.Info,
        publicKey: PublicKey = ModuleSigning.pinnedPublicKey(),
        expectedFingerprint: String = ModuleSigning.PINNED_FINGERPRINT
    ): Boolean = ModuleSigning.verify(listBytes, info, publicKey, expectedFingerprint)

    /** The entry covering exactly this release (id + version_code), or null. */
    fun find(entries: List<Entry>, moduleId: String, versionCode: Long): Entry? =
        entries.firstOrNull { it.id == moduleId && it.versionCode == versionCode }

    /**
     * The install gate the Store enforces: a module may install
     * only when no verified revocation covers it. Kept as a named
     * function so the rule is unit-tested, not just implied by a
     * disabled button.
     */
    fun installAllowed(revocation: Entry?): Boolean = revocation == null
}

/**
 * Fetches the revocation list from the sovereign-modules repo (the
 * same raw-GitHub route the catalog takes), verifies it, and keeps
 * the last verified copy in the app's files dir as the offline
 * fallback. Mirrors ModuleRepositoryClient's fetch pattern.
 */
object ModuleRevocationClient {

    private const val LIST_URL =
        "https://raw.githubusercontent.com/FoxThroneLabs/sovereign-modules/main/revocations.json"
    private const val SIG_URL =
        "https://raw.githubusercontent.com/FoxThroneLabs/sovereign-modules/main/revocations.json.sig"
    private const val CACHE_LIST_NAME = "revocations.json"
    private const val CACHE_SIG_NAME = "revocations.json.sig"

    /**
     * Live first: a fetched pair that verifies is cached and
     * returned as LIVE. Any failure — offline, HTTP error, bad
     * signature, malformed JSON — falls back to the cached pair,
     * which is trusted only if it verifies NOW (CACHED). When
     * neither works, NOT_CHECKED: nothing revoked, no check claimed.
     */
    suspend fun load(context: Context): ModuleRevocation.Status =
        withContext(Dispatchers.IO) {
            val listBytes = fetchBytes(LIST_URL)
            val sigBytes = fetchBytes(SIG_URL)
            if (listBytes != null && sigBytes != null) {
                verifiedStatus(listBytes, sigBytes, ModuleRevocation.Source.LIVE)
                    ?.let { status ->
                        try {
                            File(context.filesDir, CACHE_LIST_NAME).writeBytes(listBytes)
                            File(context.filesDir, CACHE_SIG_NAME).writeBytes(sigBytes)
                        } catch (e: Exception) {
                            // Caching is best-effort; the live verdict stands.
                        }
                        return@withContext status
                    }
            }
            try {
                val cachedList = File(context.filesDir, CACHE_LIST_NAME)
                val cachedSig = File(context.filesDir, CACHE_SIG_NAME)
                if (cachedList.isFile && cachedSig.isFile) {
                    verifiedStatus(
                        cachedList.readBytes(),
                        cachedSig.readBytes(),
                        ModuleRevocation.Source.CACHED
                    )?.let { return@withContext it }
                }
            } catch (e: Exception) {
                // Fall through to NOT_CHECKED.
            }
            ModuleRevocation.NOT_CHECKED
        }

    /** A Status only when the signature verifies AND the list parses; null otherwise. */
    private fun verifiedStatus(
        listBytes: ByteArray,
        sigBytes: ByteArray,
        source: ModuleRevocation.Source
    ): ModuleRevocation.Status? {
        val info = ModuleRevocation.parseSignature(
            String(sigBytes, Charsets.UTF_8)
        ) ?: return null
        if (!ModuleRevocation.verifyList(listBytes, info)) return null
        val entries = ModuleRevocation.parseEntries(
            String(listBytes, Charsets.UTF_8)
        ) ?: return null
        return ModuleRevocation.Status(entries, source)
    }

    private fun fetchBytes(url: String): ByteArray? {
        return try {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "SovereignApp")
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            if (connection.responseCode != 200) {
                connection.disconnect()
                return null
            }
            val bytes = connection.inputStream.readBytes()
            connection.disconnect()
            bytes
        } catch (e: Exception) {
            null
        }
    }
}

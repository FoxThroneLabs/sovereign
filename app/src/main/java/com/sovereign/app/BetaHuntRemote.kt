package com.sovereign.app

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The egg hunt's adjudicator — ENGINE ONLY, safe to publish.
 *
 * The app no longer knows which door is the real egg or what the typed
 * secrets are. For every find it asks the worker (POST /hunt/attempt) and
 * the worker — which alone holds the answers — replies egg / decoy / wrong,
 * and limits how many guesses an install may make. This file carries no
 * answers; it only sends attempts and reads the verdict.
 *
 * Privacy: typed attempts are sent only when they pass a tight local gate
 * (a short single word for the terminal, a short plain phrase for the
 * catalog search), so real shell commands and ordinary searches never leave
 * the phone.
 */
object BetaHuntRemote {

    enum class Verdict {
        /** The real egg. */
        EGG,
        /** A real door, but a decoy (plays its hollow/decoy scene). */
        DECOY,
        /** Not a match (wrong typed secret, or unknown door). */
        WRONG,
        /** Too many attempts for now; ask again later. */
        RATE_LIMITED,
        /** Couldn't reach the worker (offline, timeout, bad reply). */
        UNAVAILABLE
    }

    /** Kept per set: a December win must not show up as a January one. */
    internal val WON_PREF: String get() = "beta_egg_won_${BetaEggBoardRules.SET_ID}"

    /**
     * Terminal gate: a short single word, letters/digits only. No spaces and
     * no shell metacharacters, so a real command is never sent to the worker.
     */
    fun isSendableWord(s: String): Boolean {
        val t = s.trim()
        return t.isNotEmpty() && t.length <= 12 && t.all { it.isLetterOrDigit() }
    }

    /**
     * Catalog-search gate: a short plain phrase — up to three words of
     * letters/digits with spaces or hyphens, no metacharacters. Keeps the
     * two-word catalog secret workable while leaving longer or odd queries
     * on the phone.
     */
    fun isSendablePhrase(s: String): Boolean {
        val t = s.trim()
        if (t.isEmpty() || t.length > 24) return false
        if (t.split(Regex("\\s+")).size > 3) return false
        return t.all { it.isLetterOrDigit() || it == ' ' || it == '-' }
    }

    /** True once this phone has had a find confirmed as the real egg. */
    fun hasWon(context: Context): Boolean =
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            .getBoolean(WON_PREF, false)

    fun markWon(context: Context) {
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean(WON_PREF, true).apply()
    }

    /**
     * Ask the worker to judge an attempt on [doorId]. [secret] is the typed
     * guess for a typed door, or null for a door opened by taps/gesture/idle.
     * Never throws: any failure is reported as [Verdict.UNAVAILABLE].
     */
    suspend fun judge(context: Context, doorId: String, secret: String?): Verdict =
        withContext(Dispatchers.IO) {
            var lastError: String? = null
            // Retry transient network failures: a single blip (network switch,
            // cold TLS) used to fail the whole find with no sign why.
            repeat(3) { attempt ->
                try {
                    val payload = JSONObject()
                        .put("installId", GalleryStore.installId(context))
                        .put("doorId", doorId)
                    if (secret != null) payload.put("secret", secret)

                    val url = URL(GalleryStore.WORKER_BASE + "/hunt/attempt")
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 12000
                        readTimeout = 12000
                        doOutput = true
                        setRequestProperty("content-type", "application/json")
                    }
                    conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
                    conn.disconnect()
                    val result = JSONObject(body).optString("result", "")
                    android.util.Log.i(
                        "HuntJudge",
                        "door=$doorId attempt=${attempt + 1} http=$code result=$result"
                    )
                    return@withContext when (result) {
                        "egg" -> Verdict.EGG
                        "decoy" -> Verdict.DECOY
                        "wrong" -> Verdict.WRONG
                        "rate_limited" -> Verdict.RATE_LIMITED
                        else -> Verdict.UNAVAILABLE
                    }
                } catch (e: Exception) {
                    lastError = "${e.javaClass.simpleName}: ${e.message}"
                    android.util.Log.w(
                        "HuntJudge",
                        "door=$doorId attempt=${attempt + 1} FAILED: $lastError"
                    )
                }
            }
            android.util.Log.w("HuntJudge", "door=$doorId all attempts failed: $lastError")
            Verdict.UNAVAILABLE
        }
}

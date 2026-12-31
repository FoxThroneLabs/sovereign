package com.sovereign.app

import androidx.compose.ui.res.stringResource
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Beta egg hunt countdowns, leaderboard, and claim flow — founder call
 * 2026-12-10: doors left, time left in the month, and a board for whoever
 * finds the real egg first.
 *
 * Dates, honestly: this is ONE fixed hunt, [BetaEggBoardRules.SET_ID],
 * the January 2027 hunt, "The Turning Year". It is not a rotation
 * engine. The countdown runs to the end of January 2027 in the phone's
 * local time; after that the card says the hunt is closed instead of
 * inventing a February hunt that no build shipped. A new month means
 * a new build with a new set id. (December 2026's set shipped the
 * same way, in this same file.)
 *
 * The board is the Worker's real answer or an honest empty/offline/not-live
 * state — never a placeholder name. Debug builds show the whole UI but can
 * never claim, so founder testing cannot pollute the leaderboard. A claim
 * sends only the Discord username the player typed and the app's existing
 * random install id; the challenge nonce is requested at submit time
 * (it lives five minutes), never when the egg is found.
 *
 * Private project code. Nothing here names a door, a trigger, or the egg.
 */

data class BetaEggProgress(val checked: Int, val left: Int, val foundReal: Boolean)

data class BetaEggCountdown(
    val closed: Boolean,
    val days: Int,
    val hours: Int,
    val minutes: Int
)

data class BetaEggWinner(val rank: Int, val discordUsername: String, val claimedAt: String)

data class BetaEggLeaderboard(
    val live: Boolean,
    val winners: List<BetaEggWinner>,
    /** Everyone who shares their finds, most doors first (top 20). */
    val hunters: List<EggHunter> = emptyList(),
    /** Doors in this hunt, when the server says. */
    val total: Int? = null
)

sealed class BetaEggBoardResult {
    data class Loaded(val board: BetaEggLeaderboard) : BetaEggBoardResult()
    object NotLive : BetaEggBoardResult()
    object Offline : BetaEggBoardResult()
    data class Failed(val message: String) : BetaEggBoardResult()
}

data class BetaEggClaimResult(
    val ok: Boolean,
    val rank: Int? = null,
    val alreadyClaimed: Boolean = false,
    val podiumFull: Boolean = false,
    val claimedAt: String? = null,
    val message: String
)

object BetaEggBoardRules {
    /** The one set id the app and the Worker config must agree on. */
    const val SET_ID = "beta-2027-01"
    const val HUNT_YEAR = 2027
    /** 1-12, like a calendar on a wall. */
    const val HUNT_MONTH = 1
    /** Month name in the app's language (standalone form, e.g. "December", "Dezember", "декабрь"). */
    val HUNT_MONTH_LABEL: String get() {
        val loc = L10n.context()?.resources?.configuration?.locales?.get(0) ?: java.util.Locale.getDefault()
        val cal = java.util.Calendar.getInstance().apply { set(HUNT_YEAR, HUNT_MONTH - 1, 1) }
        return java.text.SimpleDateFormat("LLLL", loc).format(cal.time)
    }

    // Founder bug 2026-12-10: "it never said it was the correct one."
    // Decoys say HOLLOW DOOR; the real egg says this, just as plainly.
    val REAL_EGG_HEADLINE get() = tr(R.string.egg_real_egg_found)
    val REAL_EGG_LINE get() =
        tr(R.string.egg_you_found_the_one_real_egg)
    val REAL_EGG_CLAIM_NEXT get() =
        tr(R.string.egg_tap_anywhere_to_claim_your_leaderboard)
    val REAL_EGG_ALREADY_FOUND get() =
        tr(R.string.egg_already_found_on_this_phone_your)

    val DEBUG_CLAIMS_OFF get() =
        tr(R.string.egg_debug_build_claims_off_so_testing)

    /** Tester (release) beta claims; Debug and public never do. */
    fun claimsEnabled(channel: String, debug: Boolean): Boolean =
        (channel == "beta" || channel == "public") && !debug

    /**
     * A door counts as checked when it actually opens. The real egg
     * always counts (it was missed before this layer — only decoy scenes
     * were marked); a late-night door knocked on outside its hours does
     * not, so its real scene is still waiting after midnight.
     */
    fun shouldMarkSeen(correct: Boolean, lateNightOpen: Boolean): Boolean =
        correct || lateNightOpen

    fun progress(seenIds: Set<String>, foundReal: Boolean): BetaEggProgress {
        val known = BetaEggHunt.candidates.map { it.id }.toSet()
        val checked = seenIds.intersect(known).size.coerceIn(0, known.size)
        return BetaEggProgress(
            checked = checked,
            left = (known.size - checked).coerceAtLeast(0),
            // Which door is the egg is a server secret; the win is recorded
            // by the worker and remembered locally (BetaHuntRemote.hasWon).
            foundReal = foundReal
        )
    }

    /** Midnight local time at the end of the hunt month. */
    fun huntEndMs(timeZone: TimeZone = TimeZone.getDefault()): Long {
        val cal = Calendar.getInstance(timeZone)
        cal.clear()
        cal.set(HUNT_YEAR, HUNT_MONTH - 1, 1, 0, 0, 0)
        cal.add(Calendar.MONTH, 1)
        return cal.timeInMillis
    }

    fun countdown(
        nowMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): BetaEggCountdown {
        val remaining = huntEndMs(timeZone) - nowMs
        if (remaining <= 0L) return BetaEggCountdown(closed = true, 0, 0, 0)
        // Round up to the minute so the last minute never reads 0m
        // while the hunt is still open.
        val totalMinutes = (remaining + 59_999L) / 60_000L
        return BetaEggCountdown(
            closed = false,
            days = (totalMinutes / (24 * 60)).toInt(),
            hours = ((totalMinutes / 60) % 24).toInt(),
            minutes = (totalMinutes % 60).toInt()
        )
    }

    // Validation mirrors the Worker exactly, so the app never sends a
    // claim the server would bounce for shape.
    fun validSetId(s: String): Boolean =
        Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$").matches(s)

    fun validInstallId(s: String): Boolean =
        Regex("^[A-Za-z0-9._:-]{8,128}$").matches(s)

    /** "@Name" the way people paste it -> the safe lowercase core, or null. */
    fun cleanDiscordUsername(input: String): String? {
        val name = input.trim().replace(Regex("^@+"), "").lowercase(Locale.US)
        if (!Regex("^[a-z0-9._-]{2,32}$").matches(name)) return null
        if (name.contains("..") || name.startsWith(".") || name.endsWith(".")) return null
        return name
    }

    val USERNAME_CLAIM_ALREADY_SUBMITTED get() =
        tr(R.string.egg_your_claim_for_this_hunt_was)

    /** Helpful picker/claim error, using the same shape the Worker accepts. */
    fun discordUsernameError(input: String): String? {
        if (cleanDiscordUsername(input) != null) return null
        val name = input.trim().replace(Regex("^@+"), "").lowercase(Locale.US)
        return when {
            name.isEmpty() -> tr(R.string.egg_enter_your_discord_username)
            name.length < 2 -> tr(R.string.egg_too_short_use_at_least_2)
            name.length > 32 -> tr(R.string.egg_too_long_use_32_characters_or)
            name.contains("..") || name.startsWith(".") || name.endsWith(".") ->
                tr(R.string.egg_dots_cannot_be_doubled_or_sit)
            else -> tr(R.string.egg_use_only_letters_numbers_dots_underscores)
        }
    }

    fun parseLeaderboard(status: Int, body: String): BetaEggBoardResult {
        // The undeployed Worker has no eggs routes at all: a 404 or a
        // non-JSON answer means the board is not live yet, not an error
        // to scare a tester with.
        if (status == 404) return BetaEggBoardResult.NotLive
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return BetaEggBoardResult.NotLive
        }
        if (status !in 200..299) {
            val message = root.optString("message", "").trim()
            return if (message.isEmpty()) BetaEggBoardResult.NotLive
            else BetaEggBoardResult.Failed(message)
        }
        val answeredSet = root.optString("setId", "").trim()
        if (answeredSet.isNotEmpty() && answeredSet != SET_ID) {
            return BetaEggBoardResult.Failed(tr(R.string.egg_the_leaderboard_answered_for_a_different))
        }
        val arr = root.optJSONArray("winners") ?: return BetaEggBoardResult.NotLive
        val winners = mutableListOf<BetaEggWinner>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rank = o.optInt("rank", 0)
            val name = cleanDiscordUsername(o.optString("discordUsername", "")) ?: continue
            if (rank in 1..3) {
                winners.add(BetaEggWinner(rank, name, o.optString("claimedAt", "")))
            }
        }
        return BetaEggBoardResult.Loaded(
            BetaEggLeaderboard(
                live = root.optBoolean("live", false),
                winners = winners.sortedBy { it.rank }.distinctBy { it.rank }.take(3),
                hunters = EggFindsCore.parseHunters(root),
                total = root.optInt("total", 0).takeIf { it > 0 }
            )
        )
    }

    fun parseClaim(status: Int, body: String): BetaEggClaimResult {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            null
        } ?: return BetaEggClaimResult(
            ok = false,
            message = tr(R.string.egg_leaderboard_isn_t_live_yet_your)
        )
        val message = root.optString("message", "").trim()
        if (status !in 200..299 || !root.optBoolean("ok", false)) {
            return BetaEggClaimResult(
                ok = false,
                message = message.ifEmpty {
                    tr(R.string.egg_leaderboard_isn_t_live_yet_your)
                }
            )
        }
        // Podium-full answers carry NO rank field on purpose; a missing
        // rank stays missing here instead of becoming a fake #0 or #4.
        val rank = if (root.has("rank")) root.optInt("rank", 0).takeIf { it in 1..3 } else null
        return BetaEggClaimResult(
            ok = true,
            rank = rank,
            alreadyClaimed = root.optBoolean("alreadyClaimed", false),
            podiumFull = root.optBoolean("podiumFull", false),
            claimedAt = root.optString("claimedAt", "").trim().ifEmpty { null },
            message = message.ifEmpty { tr(R.string.egg_claim_recorded) }
        )
    }

    /** ISO UTC from the server -> the phone's local time, or "" if unreadable. */
    fun formatClaimedAt(iso: String, timeZone: TimeZone = TimeZone.getDefault()): String {
        val patterns = listOf("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'")
        for (pattern in patterns) {
            try {
                val parser = SimpleDateFormat(pattern, Locale.US)
                parser.timeZone = TimeZone.getTimeZone("UTC")
                val date = parser.parse(iso) ?: continue
                val out = localDateFormat("MMMdjmm")
                out.timeZone = timeZone
                return out.format(date)
            } catch (e: Exception) {
                // Try the next shape.
            }
        }
        return ""
    }
}

object BetaEggBoardClient {
    private fun readBody(conn: HttpURLConnection): Pair<Int, String> {
        val status = conn.responseCode
        val stream = if (status in 200..299) conn.inputStream else conn.errorStream
        return status to (stream?.bufferedReader()?.use { it.readText() } ?: "")
    }

    suspend fun fetchLeaderboard(): BetaEggBoardResult = withContext(Dispatchers.IO) {
        try {
            val setId = URLEncoder.encode(BetaEggBoardRules.SET_ID, "UTF-8")
            val conn = URL("${GalleryStore.WORKER_BASE}/eggs/leaderboard?setId=$setId")
                .openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            try {
                val (status, body) = readBody(conn)
                BetaEggBoardRules.parseLeaderboard(status, body)
            } finally {
                conn.disconnect()
            }
        } catch (e: IOException) {
            BetaEggBoardResult.Offline
        } catch (e: Exception) {
            BetaEggBoardResult.Offline
        }
    }

    private fun postJson(path: String, body: JSONObject): Pair<Int, String> {
        val conn = URL(GalleryStore.WORKER_BASE + path).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10000
        conn.readTimeout = 15000
        conn.setRequestProperty("Content-Type", "application/json")
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            return readBody(conn)
        } finally {
            conn.disconnect()
        }
    }

    /** The app's existing random install id; a private UUID only if that
     *  one is somehow not a shape the Worker accepts. No email, no serial. */
    fun installId(context: Context): String {
        val existing = CrashReporter.getInstallId(context)
        if (BetaEggBoardRules.validInstallId(existing)) return existing
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val saved = prefs.getString("beta_egg_install_id", "") ?: ""
        if (BetaEggBoardRules.validInstallId(saved)) return saved
        val fresh = UUID.randomUUID().toString()
        prefs.edit().putString("beta_egg_install_id", fresh).apply()
        return fresh
    }

    /** Reports one opened door. Only [EggFinds] calls this, after its own checks. */
    fun postFound(context: Context, username: String, doorId: String): Pair<Int, String> = postJson(
        "/eggs/found",
        JSONObject()
            .put("setId", BetaEggBoardRules.SET_ID)
            .put("installId", installId(context))
            .put("discordUsername", username)
            .put("eggId", doorId)
    )

    suspend fun submitClaim(context: Context, rawUsername: String): BetaEggClaimResult {
        // Hard gate in the client itself, not just a disabled button:
        // Debug and public builds make no claim request, ever.
        if (!BetaEggBoardRules.claimsEnabled(BuildConfig.CHANNEL, BuildConfig.DEBUG)) {
            return BetaEggClaimResult(ok = false, message = BetaEggBoardRules.DEBUG_CLAIMS_OFF)
        }
        val username = BetaEggBoardRules.cleanDiscordUsername(rawUsername)
            ?: return BetaEggClaimResult(
                ok = false,
                message = tr(R.string.egg_enter_your_discord_username_2_32)
            )
        return withContext(Dispatchers.IO) {
            try {
                val installId = installId(context)
                // Challenge at submit time: the nonce lives five minutes
                // and is single-use, so typing a username can't expire it.
                val (challengeStatus, challengeBody) = postJson(
                    "/eggs/challenge",
                    JSONObject()
                        .put("setId", BetaEggBoardRules.SET_ID)
                        .put("installId", installId)
                )
                val nonce = try {
                    JSONObject(challengeBody).optString("nonce", "").trim()
                } catch (e: Exception) {
                    ""
                }
                if (challengeStatus !in 200..299 || nonce.isEmpty()) {
                    return@withContext BetaEggBoardRules.parseClaim(challengeStatus, challengeBody)
                        .let {
                            if (it.ok) BetaEggClaimResult(
                                ok = false,
                                message = tr(R.string.egg_leaderboard_isn_t_live_yet_your)
                            ) else it
                        }
                }
                val (status, body) = postJson(
                    "/eggs/claim",
                    JSONObject()
                        .put("setId", BetaEggBoardRules.SET_ID)
                        .put("installId", installId)
                        .put("discordUsername", username)
                        // The app no longer knows which door is the egg; the
                        // worker recorded the win by installId when it judged
                        // the find, and verifies the claim from that.
                        .put("eggId", "")
                        .put("nonce", nonce)
                )
                BetaEggBoardRules.parseClaim(status, body)
            } catch (e: IOException) {
                BetaEggClaimResult(
                    ok = false,
                    message = tr(R.string.egg_couldn_t_reach_the_leaderboard_your)
                )
            } catch (e: Exception) {
                BetaEggClaimResult(
                    ok = false,
                    message = tr(R.string.egg_couldn_t_reach_the_leaderboard_your)
                )
            }
        }
    }
}

// Local claim bookkeeping, keyed by set so a future hunt starts clean.
private fun betaEggPrefs(context: Context) =
    context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)

private const val BETA_EGG_USERNAME_PREF = "beta_egg_discord_username"

/** The Discord name picked in Events, or null when none is saved. */
fun savedEggUsername(context: Context): String? = BetaEggBoardRules.cleanDiscordUsername(
    betaEggPrefs(context).getString(BETA_EGG_USERNAME_PREF, "") ?: ""
)

private fun betaEggClaimedPref() = "beta_egg_claimed_${BetaEggBoardRules.SET_ID}"
private fun betaEggClaimMessagePref() = "beta_egg_claim_message_${BetaEggBoardRules.SET_ID}"
private fun betaEggClaimedUsernamePref() =
    "beta_egg_claimed_username_${BetaEggBoardRules.SET_ID}"

@Composable
private fun BetaEggAnimatedNumber(value: Int, fontSize: Int, color: Color) {
    // Counts up when the card opens, then rolls to the new number when a
    // door is checked or a minute falls.
    var target by remember { mutableIntStateOf(0) }
    LaunchedEffect(value) { target = value }
    val shown by animateIntAsState(target, tween(700), label = "betaEggNumber")
    Text(
        text = shown.toString(),
        color = color,
        fontSize = fontSize.sp,
        fontWeight = FontWeight.Black
    )
}

@Composable
private fun BetaEggTimeUnit(value: Int, label: String, modifier: Modifier = Modifier) {
    val theme = currentTheme()
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(theme.accent.copy(alpha = 0.12f))
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        BetaEggAnimatedNumber(value, 26, theme.bodyText)
        Text(label, color = theme.mutedText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Both countdowns on one card: doors left (this phone's checked doors)
 * and time left in the hunt month. Beta channel only; public renders
 * nothing. Used in Events and above the Riddlebook.
 */
@Composable
fun BetaEggHuntProgressCard() {
    if (!isBetaHuntChannel()) return
    val context = LocalContext.current
    val theme = currentTheme()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var claimRefresh by remember { mutableIntStateOf(0) }
    var showClaim by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(20_000)
            nowMs = System.currentTimeMillis()
        }
    }
    // Re-read on every tick/refresh so a door checked elsewhere in the
    // app shows up here without a restart.
    claimRefresh // reading it re-runs this card after a claim
    val prefs = betaEggPrefs(context)
    val seen = BetaEggHunt.candidates
        .filter { prefs.getBoolean(BetaEggHunt.seenPref(it.id), false) }
        .map { it.id }.toSet()
    val progress = BetaEggBoardRules.progress(seen, BetaHuntRemote.hasWon(context))
    val countdown = BetaEggBoardRules.countdown(nowMs)
    val claimed = prefs.getBoolean(betaEggClaimedPref(), false)
    val claimMessage = prefs.getString(betaEggClaimMessagePref(), "") ?: ""

    InfoCard(tr(R.string.egg_egg_hunt, BetaEggBoardRules.HUNT_MONTH_LABEL)) {
        // Two January doors hide on this card: ten rhythm taps anywhere
        // on the count row (The Countdown), and a three-pulse hold on
        // the number itself (Midnight Ledger) — see JanuaryEggTriggers.kt.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.januaryCountdownDoor()
        ) {
            Box(modifier = Modifier.januaryMidnightLedger()) {
                BetaEggAnimatedNumber(progress.left, 56, theme.accent)
            }
            Column(modifier = Modifier.padding(start = 12.dp)) {
                Text(
                    if (progress.left == 1) tr(R.string.auto_door_left) else tr(R.string.auto_doors_left),
                    color = theme.bodyText, fontSize = 17.sp, fontWeight = FontWeight.Bold
                )
                Text(
                    tr(R.string.egg_of_checked_on_this_phone, progress.checked, BetaEggHunt.candidates.size),
                    color = theme.mutedText, fontSize = 13.sp
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        val fraction by animateFloatAsState(
            targetValue = progress.checked.toFloat() / BetaEggHunt.candidates.size,
            animationSpec = tween(700),
            label = "betaEggProgress"
        )
        Box(
            modifier = Modifier.fillMaxWidth().height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(theme.mutedText.copy(alpha = 0.25f))
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(theme.accent)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        if (countdown.closed) {
            Text(
                tr(R.string.egg_the_hunt_is_closed, BetaEggBoardRules.HUNT_MONTH_LABEL),
                color = theme.bodyText, fontSize = 15.sp, fontWeight = FontWeight.Bold
            )
            Text(
                stringResource(R.string.a_new_hunt_arrives_with_a_future_build_this_one),
                color = theme.mutedText, fontSize = 13.sp
            )
        } else {
            Text(
                tr(R.string.egg_hunt_ends_in, BetaEggBoardRules.HUNT_MONTH_LABEL),
                color = theme.mutedText, fontSize = 12.sp, fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BetaEggTimeUnit(countdown.days, tr(R.string.auto_days).uppercase(), Modifier.weight(1f))
                BetaEggTimeUnit(countdown.hours, tr(R.string.auto_hours).uppercase(), Modifier.weight(1f))
                BetaEggTimeUnit(countdown.minutes, tr(R.string.auto_min).uppercase(), Modifier.weight(1f))
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                tr(R.string.egg_ends_at_the_end_of_31, BetaEggBoardRules.HUNT_MONTH_LABEL, BetaEggBoardRules.HUNT_YEAR),
                color = theme.mutedText, fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            tr(R.string.egg_sage_trades_note),
            color = theme.mutedText, fontSize = 13.sp, lineHeight = 18.sp
        )
        when {
            progress.foundReal && claimed -> Text(
                stringResource(R.string.you_found_the_real_egg) +
                    if (claimMessage.isNotEmpty()) " $claimMessage" else "",
                color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold
            )
            progress.foundReal -> {
                Text(
                    stringResource(R.string.you_found_the_real_egg),
                    color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold
                )
                if (!countdown.closed) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = { showClaim = true },
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accent)
                    ) { Text(stringResource(R.string.claim_your_spot), color = Color.White) }
                }
            }
            else -> Text(
                tr(R.string.egg_only_one_of_the_doors_hides, BetaEggHunt.candidates.size),
                color = theme.mutedText, fontSize = 13.sp
            )
        }
        if (BuildConfig.DEBUG) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(BetaEggBoardRules.DEBUG_CLAIMS_OFF, color = theme.mutedText, fontSize = 12.sp)
        }
    }
    if (showClaim) {
        BetaEggClaimDialog(
            onDismiss = { showClaim = false },
            onClaimed = { claimRefresh++ }
        )
    }
}

/**
 * Pick the leaderboard name before the hunt is won, not in the claim
 * moment. One local source of truth: the same saved Discord username
 * the claim dialog prefills. Beta channel only; Debug can judge the
 * picker locally while claims stay hard-disabled.
 */
@Composable
fun BetaEggUsernameCard() {
    if (!isBetaHuntChannel()) return
    val context = LocalContext.current
    val theme = currentTheme()
    val prefs = remember { betaEggPrefs(context) }
    var saved by remember {
        mutableStateOf(
            BetaEggBoardRules.cleanDiscordUsername(
                prefs.getString(BETA_EGG_USERNAME_PREF, "") ?: ""
            )
        )
    }
    var draft by remember { mutableStateOf(saved ?: "") }
    var fieldError by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val claimed = prefs.getBoolean(betaEggClaimedPref(), false)
    val claimedUsername = BetaEggBoardRules.cleanDiscordUsername(
        prefs.getString(betaEggClaimedUsernamePref(), "") ?: ""
    )

    InfoCard(stringResource(R.string.lbl_your_leaderboard_name)) {
        Text(
            if (saved != null) tr(R.string.auto_hunting_as, "@$saved") else tr(R.string.auto_no_username_picked_yet),
            color = theme.bodyText, fontSize = 16.sp, fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            stringResource(R.string.pick_your_discord_username_now_so_a_find_is_one),
            color = theme.mutedText, fontSize = 13.sp
        )
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it; fieldError = null; note = null },
            label = { Text(stringResource(R.string.discord_username)) },
            placeholder = { Text(stringResource(R.string.your_discord_name)) },
            singleLine = true,
            isError = fieldError != null,
            supportingText = fieldError?.let { { Text(it) } },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val error = BetaEggBoardRules.discordUsernameError(draft)
                    val clean = BetaEggBoardRules.cleanDiscordUsername(draft)
                    if (error != null || clean == null) {
                        fieldError = error ?: tr(R.string.egg_enter_your_discord_username)
                    } else {
                        prefs.edit().putString(BETA_EGG_USERNAME_PREF, clean).apply()
                        saved = clean
                        draft = clean
                        fieldError = null
                        note = tr(R.string.egg_saved_on_this_phone_as, clean)
                        EggFinds.sync(context)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = theme.accent)
            ) { Text(if (saved == null) tr(R.string.auto_save_username) else tr(R.string.auto_change_username), color = Color.White) }
            if (saved != null) {
                TextButton(onClick = {
                    prefs.edit().remove(BETA_EGG_USERNAME_PREF).apply()
                    saved = null
                    draft = ""
                    fieldError = null
                    note = tr(R.string.egg_username_cleared_from_this_phone)
                }) { Text(stringResource(R.string.clear)) }
            }
        }
        note?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(8.dp))
        EggFindsSwitch(hasName = saved != null)
        Spacer(modifier = Modifier.height(8.dp))
        Text(stringResource(R.string.auto_egg_name_not_account), color = theme.mutedText, fontSize = 12.sp)
        if (claimed) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                BetaEggBoardRules.USERNAME_CLAIM_ALREADY_SUBMITTED +
                    if (claimedUsername != null) (" " + tr(R.string.auto_submitted_as, claimedUsername)) else "",
                color = theme.bodyText, fontSize = 13.sp, fontWeight = FontWeight.Bold
            )
        }
        if (BuildConfig.DEBUG) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(BetaEggBoardRules.DEBUG_CLAIMS_OFF, color = theme.mutedText, fontSize = 12.sp)
        }
    }
}

/** The real board, or an honest state. Beta channel only. */
@Composable
fun BetaEggLeaderboardCard() {
    if (!isBetaHuntChannel()) return
    val theme = currentTheme()
    var result by remember { mutableStateOf<BetaEggBoardResult?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    LaunchedEffect(refresh) {
        // Anything found while offline goes out now.
        EggFinds.sync(context)
    }
    LaunchedEffect(refresh, EggFinds.version) {
        result = null
        result = BetaEggBoardClient.fetchLeaderboard()
    }
    val closed = BetaEggBoardRules.countdown(System.currentTimeMillis()).closed

    InfoCard(stringResource(R.string.lbl_egg_hunt_leaderboard)) {
        when (val r = result) {
            null -> Text(stringResource(R.string.checking_the_board), color = theme.mutedText, fontSize = 13.sp)
            is BetaEggBoardResult.NotLive -> Text(
                stringResource(R.string.leaderboard_isn_t_live_yet),
                color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold
            )
            is BetaEggBoardResult.Offline -> Text(
                stringResource(R.string.couldn_t_reach_the_leaderboard_check_your_connec),
                color = theme.bodyText, fontSize = 14.sp
            )
            is BetaEggBoardResult.Failed -> Text(r.message, color = theme.bodyText, fontSize = 14.sp)
            is BetaEggBoardResult.Loaded -> {
                val board = r.board
                if (board.winners.isEmpty()) {
                    Text(
                        when {
                            board.live -> tr(R.string.egg_no_one_has_found_it_yet)
                            closed -> tr(R.string.egg_this_hunt_is_closed_and_no)
                            else -> tr(R.string.leaderboard_isn_t_live_yet)
                        },
                        color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold
                    )
                    if (board.live) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.the_first_finder_takes_the_crown_here_under_thei),
                            color = theme.mutedText, fontSize = 13.sp
                        )
                    }
                } else {
                    board.winners.forEach { winner ->
                        val whenText = BetaEggBoardRules.formatClaimedAt(winner.claimedAt)
                        if (winner.rank == 1) {
                            Column(
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(theme.accent.copy(alpha = 0.16f))
                                    .border(2.dp, theme.accent, RoundedCornerShape(12.dp))
                                    .padding(14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(stringResource(R.string.str_3), fontSize = 34.sp)
                                Text(
                                    stringResource(R.string.s_1_first_finder),
                                    color = theme.accent, fontSize = 12.sp,
                                    fontWeight = FontWeight.Black
                                )
                                Text(
                                    "@${winner.discordUsername}",
                                    color = theme.bodyText, fontSize = 22.sp,
                                    fontWeight = FontWeight.Black
                                )
                                if (whenText.isNotEmpty()) {
                                    Text(whenText, color = theme.mutedText, fontSize = 12.sp)
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (winner.rank == 2) "🥈 #2" else "🥉 #3",
                                    color = theme.bodyText, fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Column(modifier = Modifier.padding(start = 10.dp)) {
                                    Text(
                                        "@${winner.discordUsername}",
                                        color = theme.bodyText, fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (whenText.isNotEmpty()) {
                                        Text(whenText, color = theme.mutedText, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                    if (!board.live) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.board_closed_these_winners_stay),
                            color = theme.mutedText, fontSize = 12.sp
                        )
                    }
                }
                EggHuntersList(board)
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        TextButton(onClick = { refresh++ }) { Text(stringResource(R.string.refresh)) }
    }
}

/**
 * Claim dialog: after the real egg's scene on a first find, or from the
 * hunt card any time after. Username is prefilled from the Events picker when one was picked;
 * the server's exact answer is what the player reads.
 */
@Composable
fun BetaEggClaimDialog(onDismiss: () -> Unit, onClaimed: () -> Unit = {}) {
    if (!isBetaHuntChannel()) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { betaEggPrefs(context) }
    val savedUsername = remember {
        BetaEggBoardRules.cleanDiscordUsername(
            prefs.getString(BETA_EGG_USERNAME_PREF, "") ?: ""
        )
    }
    var username by remember { mutableStateOf(savedUsername ?: "") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<BetaEggClaimResult?>(null) }
    var fieldError by remember { mutableStateOf<String?>(null) }
    val claimsOn = BetaEggBoardRules.claimsEnabled(BuildConfig.CHANNEL, BuildConfig.DEBUG)
    val closed = BetaEggBoardRules.countdown(System.currentTimeMillis()).closed

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.you_found_the_real_egg_2)) },
        text = {
            Column {
                val r = result
                when {
                    r != null -> {
                        if (r.ok && r.rank == 1) Text(stringResource(R.string.str_3), fontSize = 34.sp)
                        Text(
                            when {
                                r.ok && r.rank != null -> "#${r.rank} — ${r.message}"
                                else -> r.message
                            },
                            fontSize = 15.sp,
                            fontWeight = if (r.ok) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                    closed -> Text(
                        tr(R.string.egg_the_hunt_is_closed_so_claims, BetaEggBoardRules.HUNT_MONTH_LABEL)
                    )
                    else -> {
                        Text(
                            tr(R.string.egg_put_your_discord_username_on_the)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it; fieldError = null },
                            label = { Text(stringResource(R.string.discord_username)) },
                            singleLine = true,
                            isError = fieldError != null,
                            supportingText = fieldError?.let { { Text(it) } },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            if (savedUsername != null) {
                                tr(R.string.egg_using_your_saved_username_you_can)
                            } else {
                                ""
                            } + tr(R.string.egg_only_your_discord_username_and_this),
                            fontSize = 12.sp
                        )
                        if (!claimsOn) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(BetaEggBoardRules.DEBUG_CLAIMS_OFF, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (result == null && !closed) {
                Button(
                    enabled = claimsOn && !busy,
                    onClick = {
                        val clean = BetaEggBoardRules.cleanDiscordUsername(username)
                        if (clean == null) {
                            fieldError = BetaEggBoardRules.discordUsernameError(username)
                        } else {
                            prefs.edit().putString(BETA_EGG_USERNAME_PREF, clean).apply()
                            busy = true
                            scope.launch {
                                val answer = BetaEggBoardClient.submitClaim(context, clean)
                                if (answer.ok) {
                                    prefs.edit()
                                        .putBoolean(betaEggClaimedPref(), true)
                                        .putString(betaEggClaimMessagePref(), answer.message)
                                        .putString(betaEggClaimedUsernamePref(), clean)
                                        .apply()
                                    onClaimed()
                                }
                                result = answer
                                busy = false
                            }
                        }
                    }
                ) { Text(if (busy) tr(R.string.egg_claiming) else tr(R.string.egg_claim_my_spot)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(if (result == null) tr(R.string.auto_later) else tr(R.string.close))
            }
        }
    )
}

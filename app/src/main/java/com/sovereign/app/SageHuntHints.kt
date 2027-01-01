package com.sovereign.app

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import org.json.JSONObject

/**
 * Sage's side of the egg hunt — the founder's design, written on the
 * Events page long before it was built: "Sage trades in riddles: one
 * hint a day if you ask her, plainer as the month ages."
 *
 * The daily trade:
 *  - Ask Sage for a hunt hint (or a clue) and she serves ONE hint for
 *    the whole day, so the trade can't be farmed by asking twice, and
 *    a second ask the same day is refused in her own words.
 *  - December's trade served the day's Riddlebook entry at a depth the
 *    month had earned. January's set (founder, 2026-12-28) changed the
 *    trade: the day's door is RANDOM per hunter — drawn from a deck
 *    that never repeats a door until all fifteen have been served,
 *    and never wastes a hint on a door the hunter has already opened.
 *    The hints are this set's own lines (JanuaryEggs.sageHints), in
 *    her voice; she still never names or confirms which door is real —
 *    she doesn't know, and neither does this file.
 *
 * The Court's one answer (founder addition, 2026-12-26):
 *  - Once a month, a hunter may have Sage consult the Court on ONE
 *    named door, and the Court answers plainly: real, or decoy. The
 *    worker judges (POST /hunt/verify) and records the spend
 *    server-side, once per install per hunt — reinstalling does not
 *    buy a second question, and Sage herself never learns the answer
 *    before the Court speaks it.
 *  - The ask is two-step so the month's one question can't be spent
 *    by accident: name a door and she warns you what it costs; name
 *    the same door again and she asks.
 *  - Plain guess-confirmation asks ("is it real?") without the Court
 *    are still refused in her own words — that rule didn't change;
 *    the Court is simply the one exception, and it is the Court's
 *    answer, never hers.
 *
 * Hook (one line, top of SageAI.askSage's withContext block, right
 * after the Sage's Secret intercept):
 *     sageHuntReply(context, prompt)?.let { return@withContext it }
 */
object SageHuntHints {

    private const val PREF_LAST_DAY = "sage_hunt_hint_last_day"
    private const val PREF_COURT_PENDING_DOOR = "sage_court_pending_door"
    private const val PREF_COURT_PENDING_DAY = "sage_court_pending_day"
    private const val PREF_COURT_SPENT_SET = "sage_court_spent_set"

    /** Depth by day of the hunt month: plainer as the month ages. */
    fun tierForDay(dayOfMonth: Int): HintTier = when {
        dayOfMonth <= 10 -> HintTier.WHISPER
        dayOfMonth <= 20 -> HintTier.RIDDLE
        else -> HintTier.NUDGE
    }

    private val CONFIRM_ASKS = listOf(
        "is the egg", "is it the real", "real or decoy", "real egg or",
        "did i find", "which door is", "is that door", "is door",
        "the real egg in", "is it behind", "am i right"
    )

    private val HINT_ASKS = listOf("hint", "clue", "stuck")

    private val HUNT_WORDS = listOf("egg", "door", "hunt", "riddle")

    suspend fun reply(context: Context, prompt: String): String? {
        val p = prompt.lowercase().trim()

        // "How many trades do I have left" - hunters ask in trade language,
        // which carries no hunt word, so this is routed before the hunt-word
        // gate and answered from the real counters, never the providers.
        if (("trade" in p || "clue" in p || "hint" in p || "question" in p || "court" in p) &&
            ("how many" in p || "left" in p || "remain" in p)
        ) {
            return tradesLeft(context)
        }

        // "How do I get clues" / "how does the Court work" - teach the trades
        // in her own words, so hunters learn the canonical asks from Sage
        // herself instead of guessing phrasings the guard cannot hear.
        if (("how do i" in p || "how does" in p || "how can i" in p ||
                "what can you do" in p || "explain" in p) &&
            ("clue" in p || "hint" in p || "court" in p || "trade" in p || "egg" in p || "hunt" in p)
        ) {
            return tr(R.string.sage_hunt_rules)
        }

        // A clue or hint ask on its own is hunt enough to enter: the canonical
        // ask "what clue can you give me today" carries no hunt word.
        if (HUNT_WORDS.none { it in p } && HINT_ASKS.none { it in p }) return null

        // The Court's one answer, and plain guess-confirmation asks.
        // Both are handled before the daily hint trade.
        // Any real/fake/decoy verification ask in hunt context counts as a
        // confirmation ask, however it is phrased: the Court is the only
        // real-or-fake answer there is, once a month. Everything else gets
        // the never-confirm line and never reaches the providers.
        val verifyAsk = listOf("real", "decoy", "fake").any { it in p } &&
            listOf("is ", "if ", "tell", "which", "?", "ask", "confirm").any { it in p }
        val confirmAsk = CONFIRM_ASKS.any { it in p } || verifyAsk
        if (confirmAsk || "court" in p) {
            courtReply(context, p)?.let { return it }
            // A plain "which door is real" ask, with no Court question
            // spent, gets this set's own refusal — she never confirms.
            if (confirmAsk) return JanuaryEggs.GUARDRAIL_REAL_EGG
            // A "court" mention with no confirm ask and no named door
            // falls through to the hint trade below only if it asks
            // for one; otherwise let the providers answer normally.
            if (HINT_ASKS.none { it in p }) return null
        }

        // This set's guardrail lines (JanuaryEggs), held before the trade.
        if ((("door 8" in p) || ("ghost" in p)) &&
            ("scare" in p || "jump" in p || "haunt" in p || "afraid" in p)
        ) {
            return JanuaryEggs.GUARDRAIL_GHOST
        }
        if (("skip" in p || "bypass" in p || "just tell me" in p) &&
            HUNT_WORDS.any { it in p }
        ) {
            return JanuaryEggs.GUARDRAIL_BYPASS
        }
        // A hint ask that names its door: the day's door chooses itself.
        if (HINT_ASKS.any { it in p } && parseDoor(p) != null) {
            return JanuaryEggs.GUARDRAIL_SPECIFIC_DOOR
        }
        if (HINT_ASKS.none { it in p }) return null

        val cal = Calendar.getInstance()
        val inHuntMonth =
            cal.get(Calendar.YEAR) == BetaEggBoardRules.HUNT_YEAR &&
                (cal.get(Calendar.MONTH) + 1) == BetaEggBoardRules.HUNT_MONTH
        if (!inHuntMonth) return tr(R.string.sage_hunt_closed)

        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
        if (prefs.getString(PREF_LAST_DAY, "") == today) {
            return JanuaryEggs.GUARDRAIL_SECOND_HINT
        }

        val door = pickFromDeck(prefs) ?: return null
        recordServed(prefs, door.id, today)
        return JanuaryEggs.sageHints[door.id] ?: return null
    }

    // ── January's deck ───────────────────────────────────────────────
    // One random door per hunter per day: no repeats until every door
    // has been served, then the deck reshuffles; doors the hunter has
    // already opened are never served at all.

    private const val PREF_SERVED_DECK = "sage_jan_served"

    private fun pickFromDeck(prefs: android.content.SharedPreferences): BetaEggCandidate? {
        val doors = BetaHuntKey.candidates()
            .filter { JanuaryEggs.sageHints.containsKey(it.id) }
        if (doors.isEmpty()) return null
        val opened = doors
            .filter { prefs.getBoolean(BetaEggHunt.seenPref(it.id), false) }
            .map { it.id }.toSet()
        var served = prefs.getStringSet(PREF_SERVED_DECK, emptySet())?.toSet() ?: emptySet()
        var pool = doors.filter { it.id !in served && it.id !in opened }
        if (pool.isEmpty()) {
            // The deck is spent: reshuffle, still sparing opened doors.
            prefs.edit().remove(PREF_SERVED_DECK).apply()
            served = emptySet()
            pool = doors.filter { it.id !in opened }
            if (pool.isEmpty()) pool = doors
        }
        return pool.random()
    }

    private fun recordServed(
        prefs: android.content.SharedPreferences,
        doorId: String,
        today: String
    ) {
        val served = (prefs.getStringSet(PREF_SERVED_DECK, emptySet())?.toSet()
            ?: emptySet()) + doorId
        prefs.edit()
            .putStringSet(PREF_SERVED_DECK, served)
            .putString(PREF_LAST_DAY, today)
            .apply()
    }

    // ── The Court's one answer ────────────────────────────────────────

    /** The door a prompt names, by number ("door 7") or by the
     *  distinctive word of its title ("the margin door"). */
    /** The hunter's remaining trades: today's hint and this set's Court question. */
    private fun tradesLeft(context: Context): String {
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val cal = Calendar.getInstance()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
        val hintLeft = if (prefs.getString(PREF_LAST_DAY, "") == today) 0 else 1
        val setKey = "${BetaEggBoardRules.HUNT_YEAR}-${BetaEggBoardRules.HUNT_MONTH}"
        val courtLeft = if (prefs.getString(PREF_COURT_SPENT_SET, "") == setKey) 0 else 1
        return tr(R.string.sage_trades_left, hintLeft, courtLeft)
    }

    private fun parseDoor(prompt: String): BetaEggCandidate? {
        val doors = BetaHuntKey.candidates()
        if (doors.isEmpty()) return null
        val num = Regex("""door\s*#?\s*(\d{1,2})""").find(prompt)
            ?.groupValues?.get(1)?.toIntOrNull()
        if (num != null && num in 1..doors.size) return doors[num - 1]
        return doors.firstOrNull { c ->
            val key = c.title.lowercase()
                .removePrefix("the ")
                .removeSuffix(" fox")
                .removeSuffix(" door")
                .trim()
            key.length >= 3 && key in prompt
        }
    }

    /** Returns Sage's reply for a Court-bound ask, or null when the
     *  ask names no door (the caller then gives the plain refusal). */
    private suspend fun courtReply(context: Context, prompt: String): String? {
        if (!isBetaHuntChannel()) return null
        val door = parseDoor(prompt) ?: return null
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .format(Calendar.getInstance().time)
        val pendingDoor = prefs.getString(PREF_COURT_PENDING_DOOR, "") ?: ""
        val pendingDay = prefs.getString(PREF_COURT_PENDING_DAY, "") ?: ""
        if (pendingDoor != door.id || pendingDay != today) {
            // First naming: warn what the question costs. Asking again
            // about the same door today is what spends it.
            prefs.edit()
                .putString(PREF_COURT_PENDING_DOOR, door.id)
                .putString(PREF_COURT_PENDING_DAY, today)
                .apply()
            return tr(R.string.sage_court_warn, door.title)
        }
        // Second naming of the same door: the question is spent.
        prefs.edit()
            .remove(PREF_COURT_PENDING_DOOR)
            .remove(PREF_COURT_PENDING_DAY)
            .apply()
        return askTheCourt(context, door)
    }

    /** POST /hunt/verify — the worker judges and records the spend. */
    private fun askTheCourt(context: Context, door: BetaEggCandidate): String {
        val verdict = try {
            val conn = (URL(GalleryStore.WORKER_BASE + "/hunt/verify")
                .openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("content-type", "application/json")
            }
            val payload = JSONObject()
                .put("installId", GalleryStore.installId(context))
                .put("doorId", door.id)
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            conn.disconnect()
            JSONObject(body)
        } catch (e: Exception) {
            null
        } ?: return tr(R.string.sage_court_silent)
        val result = verdict.optString("result", "")
        if (result == "real" || result == "decoy" || result == "already_used") {
            val setKey = "${BetaEggBoardRules.HUNT_YEAR}-${BetaEggBoardRules.HUNT_MONTH}"
            context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
                .edit().putString(PREF_COURT_SPENT_SET, setKey).apply()
        }
        return when (result) {
            "real" -> tr(R.string.sage_court_real, door.title)
            "decoy" -> tr(R.string.sage_court_decoy, door.title)
            "already_used" -> {
                val prevDoor = BetaHuntKey.byId(verdict.optString("doorId", ""))
                tr(
                    R.string.sage_court_used,
                    prevDoor.title,
                    verdict.optString("verdict", "")
                )
            }
            else -> tr(R.string.sage_court_silent)
        }
    }
}

/** The askSage hook; see [SageHuntHints]. */
suspend fun sageHuntReply(context: Context, prompt: String): String? =
    SageHuntHints.reply(context, prompt)

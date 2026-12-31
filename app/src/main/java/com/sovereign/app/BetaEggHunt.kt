package com.sovereign.app

import androidx.compose.ui.res.stringResource
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import java.util.Calendar
import kotlinx.coroutines.delay

/**
 * The beta hunt — ENGINE. Fifteen candidate doors are scattered around the
 * BETA build; exactly one is the real egg and the other fourteen are hollow.
 *
 * This file holds no answers. The registry (which door is correct, the tap
 * counts, the header map, the typed secrets) is the answer key, loaded from
 * [BetaHuntKey]: bundled privately in the official app, fetched from the
 * worker in open-source builds. Every trigger routes through [BetaEggOutcome]
 * so the payoff can never disagree with the key.
 *
 * Decoys play their scare-family scene (BetaHuntKey.scareStyles) the first
 * time a player finds them and plain wrong feedback after that; scenes are
 * visual only. The correct egg has no scare style.
 */

data class BetaEggCandidate(
    val id: String,
    val title: String,
    val correct: Boolean = false,
    val accent: Long = 0xFFF97316,
    val wrongLine: String = tr(R.string.egg_hollow_the_fox_was_here_the),
    /** TabHeader title that hides this door, if it lives in a header. */
    val headerTitle: String? = null,
    /** Taps needed to open this door (0 = not a tap door). */
    val taps: Int = 0,
    /** Non-tap gesture that opens it, e.g. "longpress". */
    val gesture: String? = null,
    /** SHA-256 of the normalized typed secret, if this door is typed. */
    val secretHash: String? = null
)

object BetaEggHunt {
    /** The live registry — the answer key loaded by [BetaHuntKey]. */
    val candidates: List<BetaEggCandidate> get() = BetaHuntKey.candidates()

    /** Scare family per decoy; the correct egg has none. */
    val scareStyles: Map<String, String> get() = BetaHuntKey.scareStyles()

    fun styleOf(id: String): String? = BetaHuntKey.styleOf(id)

    /** After midnight (00:00-03:59) or all of Oct 31. Month is 1-12. */
    fun isLateNightWindow(hour: Int, month: Int, day: Int): Boolean =
        hour in 0..3 || (month == 10 && day == 31)

    fun byId(id: String): BetaEggCandidate = BetaHuntKey.byId(id)

    fun forHeader(title: String): BetaEggCandidate? = BetaHuntKey.forHeader(title)

    fun seenPref(id: String): String = "beta_egg_seen_$id"

    /**
     * Full decoy animation on every find, first or repeat. (Was once-per-decoy
     * via !seenBefore; the founder wants the scene to play each time so a tap
     * is never a flat text box.) [seenBefore] is still threaded through for the
     * egg's claim flow and the seen-ledger; only the decoy scene ignores it.
     */
    fun showFullDecoyAnimation(seenBefore: Boolean): Boolean = true
}

// The egg hunt is now a feature of the single public app (beta channel was
// collapsed into public). Kept the name to avoid churn across ~15 call sites;
// it now means "is the hunt active", which is always true in this one build.
fun isBetaHuntChannel(): Boolean = true

/**
 * The one door every trigger walks through. Correct egg gets the full
 * scene every time; a decoy animates once per player, then goes plain.
 *
 * Scare families route here in one place (BetaHuntKey.scareStyles).
 */
@Composable
fun BetaEggOutcome(id: String, onDismiss: () -> Unit) {
    BetaEggOutcome(id = id, secret = null, preResolved = null, onDismiss = onDismiss)
}

/**
 * The one door every trigger walks through. The worker decides egg vs decoy
 * vs wrong — this app holds no answers. [secret] is the typed guess for a
 * typed door (null otherwise); [preResolved] lets a caller that already has
 * the worker's verdict (e.g. the terminal, which judged the word before
 * opening this) skip the call. The correct egg gets the full scene every
 * time; a decoy animates once per player, then goes plain.
 */
@Composable
fun BetaEggOutcome(
    id: String,
    secret: String?,
    preResolved: BetaHuntRemote.Verdict?,
    onDismiss: () -> Unit
) {
    val candidate = BetaEggHunt.byId(id)
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    }

    // Ask the worker to judge this find, unless the caller already knows.
    var verdict by remember(id, secret) { mutableStateOf(preResolved) }
    LaunchedEffect(id, secret, preResolved) {
        if (verdict == null) verdict = BetaHuntRemote.judge(context, id, secret)
    }
    val v = verdict
    if (v == null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.str_2)) },
            text = { Text(stringResource(R.string.the_fox_weighs_your_knock)) },
            confirmButton = {}
        )
        return
    }
    if (v == BetaHuntRemote.Verdict.RATE_LIMITED) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.too_many_knocks)) },
            text = { Text(stringResource(R.string.the_fox_has_heard_enough_for_now_rest_a_moment_t)) },
            confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.back_to_the_hunt)) } }
        )
        return
    }
    if (v == BetaHuntRemote.Verdict.UNAVAILABLE) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.the_fox_is_out_of_signal)) },
            text = { Text(stringResource(R.string.couldn_t_reach_the_hunt_just_now_check_your_conn)) },
            confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.back_to_the_hunt)) } }
        )
        return
    }

    val isEgg = v == BetaHuntRemote.Verdict.EGG
    val seenBefore = remember(id) { prefs.getBoolean(BetaEggHunt.seenPref(id), false) }
    // Late-night door keeps its hours in the tester (release) build;
    // the Debug build always shows it so the founder can judge it at
    // any hour. Outside the window it is plain hollow and NOT marked
    // seen, so the real scene is still waiting after midnight.
    val lateNightOpen = remember(id) {
        if (BetaEggHunt.styleOf(id) != "late-night" || BuildConfig.DEBUG) true
        else Calendar.getInstance().let { c ->
            BetaEggHunt.isLateNightWindow(
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MONTH) + 1,
                c.get(Calendar.DAY_OF_MONTH)
            )
        }
    }
    LaunchedEffect(v) {
        // The real egg counts as checked too (only decoy scenes were marked
        // before the countdown layer); a wrong guess and a late-night door
        // outside its hours still do not.
        if (v != BetaHuntRemote.Verdict.WRONG &&
            BetaEggBoardRules.shouldMarkSeen(isEgg, lateNightOpen)
        ) {
            prefs.edit().putBoolean(BetaEggHunt.seenPref(id), true).apply()
            EggFinds.sync(context)
        }
        if (isEgg) BetaHuntRemote.markWon(context)
    }

    // First find of the real egg: scene first, claim dialog after it.
    // Repeats go straight back; the hunt card keeps the claim reachable.
    var claimAfterScene by remember(id) { mutableStateOf(false) }
    if (claimAfterScene) {
        BetaEggClaimDialog(onDismiss = onDismiss)
        return
    }

    // Debug always replays the full scene so the founder can judge it
    // more than once; the tester build keeps once-per-decoy.
    val fullScene = v == BetaHuntRemote.Verdict.DECOY && lateNightOpen &&
        (BuildConfig.DEBUG || BetaEggHunt.showFullDecoyAnimation(seenBefore))
    when {
        isEgg -> TerminalFoxEggScene(
            onDismiss = { if (seenBefore) onDismiss() else claimAfterScene = true },
            claimNext = !seenBefore
        )
        !fullScene -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.hollow_door_2)) },
            text = { Text(autoTranslated(candidate.wrongLine)) },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.back_to_the_hunt)) }
            }
        )
        // January's haunted door: the one jump scare (see JanuaryEggScenes.kt).
        id == "last-years-ghost" -> GhostScareScene(onDismiss)
        // January decoys open onto their own art and lore fragment.
        JanuaryEggs.isJanuaryDoor(id) -> JanuaryDoorScene(candidate, onDismiss)
        id == "margin-fox" -> MarginFoxEggScene(onDismiss)
        id == "package-not-found" -> CatalogFoxEggScene(onDismiss)
        else -> {
            val accent = Color(candidate.accent)
            when (BetaEggHunt.styleOf(id)) {
                "over-tapped" -> OverTappedEggScene(candidate.title, autoTranslated(candidate.wrongLine), accent, onDismiss)
                "late-night" -> LateNightEggScene(candidate.title, autoTranslated(candidate.wrongLine), accent, onDismiss)
                "idle-stare" -> IdleStareEggScene(candidate.title, autoTranslated(candidate.wrongLine), accent, onDismiss)
                else -> DecoyEggScene(candidate.title, autoTranslated(candidate.wrongLine), accent, onDismiss)
            }
        }
    }
}

/**
 * Tap-count trigger for static text/art. The count comes from the loaded
 * key ([BetaHuntKey.tapsFor]); taps decay after 1.5 idle seconds (the
 * January set's global rule — December's was three), so it takes
 * deliberate knocking. Inert outside beta, when the key is unloaded,
 * and never attached to a control that already does something.
 */
@Composable
fun Modifier.betaEggTaps(id: String): Modifier {
    val need = BetaHuntKey.tapsFor(id)
    if (!isBetaHuntChannel() || need <= 0) return this
    var taps by remember(id) { mutableIntStateOf(0) }
    var lastTapMs by remember(id) { mutableStateOf(0L) }
    var found by remember(id) { mutableStateOf(false) }
    if (found) BetaEggOutcome(id, onDismiss = { found = false })
    return this.clickable(
        interactionSource = remember(id) { MutableInteractionSource() },
        indication = null
    ) {
        val now = System.currentTimeMillis()
        taps = if (now - lastTapMs > 1500L) 1 else taps + 1
        lastTapMs = now
        if (taps >= need) {
            taps = 0
            found = true
        }
    }
}

/** TabHeader hook: a title either hides its registry door or stays text. */
@Composable
fun Modifier.betaEggHeader(title: String): Modifier {
    val candidate = BetaEggHunt.forHeader(title) ?: return this
    if (candidate.id == "roadmap-header" && isBetaHuntChannel()) {
        // Idle/AFK stare: stay on the Roadmap screen 25 seconds and he
        // notices. The tap count also works, for impatient hunters.
        var idleFound by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(25_000)
            idleFound = true
        }
        if (idleFound) BetaEggOutcome(candidate.id, onDismiss = { idleFound = false })
    }
    return betaEggTaps(candidate.id)
}

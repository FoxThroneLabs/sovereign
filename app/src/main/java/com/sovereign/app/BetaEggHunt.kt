package com.sovereign.app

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
 * The beta hunt — founder call 2026-12-10: "15 total, only one correct."
 *
 * Fifteen candidate doors are scattered around the BETA build; exactly
 * one is the real egg and the other fourteen are hollow. This registry
 * is the single source of truth for that count (unit-tested), and every
 * trigger in the app routes through [BetaEggOutcome] so the payoff can
 * never disagree with the registry.
 *
 * Legacy eggs in beta: the Winking Fox, Court Summons, and Lineage
 * Erasure are routed in as three of the fifteen doors (their public
 * behavior is untouched). Sage's Secret and the Sleeping Fox are
 * suppressed in beta only, so testers never find a sixteenth egg
 * outside the hunt; both still work in public.
 *
 * Decoys play their scare-family scene the first time a player finds
 * them and plain wrong feedback after that. Founder chose the styles
 * 2026-12-10 and cut fake crash the same hour; scenes are visual only.
 *
 * Private project code. Egg triggers are never published.
 */

data class BetaEggCandidate(
    val id: String,
    val title: String,
    val correct: Boolean = false,
    val accent: Long = 0xFFF97316,
    val wrongLine: String = "Hollow. The fox was here, the egg was not.",
    /** TabHeader title that hides this door, if it lives in a header. */
    val headerTitle: String? = null,
    val headerTaps: Int = 0
)

object BetaEggHunt {
    val candidates: List<BetaEggCandidate> = listOf(
        // The one real egg.
        BetaEggCandidate(
            id = "terminal-fox",
            title = "The Terminal Fox",
            correct = true
        ),
        // New beta doors.
        BetaEggCandidate(
            id = "margin-fox",
            title = "The Margin Fox",
            accent = 0xFFB8543F,
            wrongLine = "Paw prints and a portrait. No egg in this margin."
        ),
        BetaEggCandidate(
            id = "package-not-found",
            title = "Package Not Found",
            accent = 0xFFEF4444,
            wrongLine = "Not in any catalog, and not the egg either."
        ),
        BetaEggCandidate(
            id = "vault-knock",
            title = "The Vault Knock",
            accent = 0xFFFBBF24,
            wrongLine = "Nine knocks on the Vault. It knocks back once, politely. Hollow."
        ),
        // Legacy eggs routed in for beta.
        BetaEggCandidate(
            id = "winking-fox",
            title = "The Winking Fox",
            wrongLine = "He winks. That is all he is giving you. Hollow door."
        ),
        BetaEggCandidate(
            id = "court-summons",
            title = "Court Summons",
            accent = 0xFFA78BFA,
            wrongLine = "The Court convenes, checks the room, and adjourns. No egg on the docket."
        ),
        BetaEggCandidate(
            id = "lineage-erasure",
            title = "Lineage Erasure",
            accent = 0xFFFF2A6D,
            wrongLine = "Target held no legacies worth erasing. No eggs, either."
        ),
        // Header doors — the big tab titles are load-bearing now.
        BetaEggCandidate(
            id = "boost-header", title = "The Boost Door", accent = 0xFFFBBF24,
            wrongLine = "All that speed and nowhere to hide an egg. Hollow.",
            headerTitle = "BOOST", headerTaps = 6
        ),
        BetaEggCandidate(
            id = "throne-header", title = "The Throne Door", accent = 0xFFA78BFA,
            wrongLine = "You knocked on the Throne itself. Bold. Hollow.",
            headerTitle = "THRONE", headerTaps = 7
        ),
        BetaEggCandidate(
            id = "spirit-header", title = "The Spirit Door", accent = 0xFF38BDF8,
            wrongLine = "The bridge hums, the fox shrugs. Hollow.",
            headerTitle = "SPIRIT LINK", headerTaps = 5
        ),
        BetaEggCandidate(
            id = "tools-header", title = "The Tools Door", accent = 0xFF4ADE80,
            wrongLine = "Every tool in the box, and none of them is an egg.",
            headerTitle = "TOOLS", headerTaps = 6
        ),
        BetaEggCandidate(
            id = "modules-header", title = "The Modules Door", accent = 0xFFF97316,
            wrongLine = "You can extend the phone. You cannot extend this door. Hollow.",
            headerTitle = "MODULES", headerTaps = 8
        ),
        BetaEggCandidate(
            id = "root-check-header", title = "The Root Check Door", accent = 0xFF4ADE80,
            wrongLine = "Verified, read back, and proven: hollow.",
            headerTitle = "ROOT CHECK", headerTaps = 5
        ),
        BetaEggCandidate(
            id = "events-header", title = "The Events Door", accent = 0xFFF472B6,
            wrongLine = "The Court's calendar has no egg scheduled here.",
            headerTitle = "Events", headerTaps = 6
        ),
        BetaEggCandidate(
            id = "roadmap-header", title = "The Roadmap Door", accent = 0xFF38BDF8,
            wrongLine = "Coming in a future version: not this egg.",
            headerTitle = "v2 Roadmap", headerTaps = 7
        )
    )

    /**
     * Scare family per decoy — founder, 2026-12-10: "Use all those
     * styles across the decoys." Five families (fake crash cut by the founder
     * 2026-12-10 so testers never think the app broke), original Sovereign
     * scenes, visual only. The correct egg has no scare style.
     */
    val scareStyles: Map<String, String> = mapOf(
        "winking-fox" to "over-tapped",
        "court-summons" to "over-tapped",
        "boost-header" to "over-tapped",
        "throne-header" to "over-tapped",
        "modules-header" to "over-tapped",
        "root-check-header" to "peek-through",
        "spirit-header" to "late-night",
        "tools-header" to "over-tapped",
        "lineage-erasure" to "peek-through",
        "vault-knock" to "peek-through",
        "margin-fox" to "peek-through",
        "events-header" to "late-night",
        "roadmap-header" to "idle-stare",
        "package-not-found" to "search-command"
    )

    fun styleOf(id: String): String? = scareStyles[id]

    /** After midnight (00:00-03:59) or all of Oct 31. Month is 1-12. */
    fun isLateNightWindow(hour: Int, month: Int, day: Int): Boolean =
        hour in 0..3 || (month == 10 && day == 31)

    fun byId(id: String): BetaEggCandidate = candidates.first { it.id == id }

    fun forHeader(title: String): BetaEggCandidate? =
        candidates.firstOrNull { it.headerTitle == title }

    fun seenPref(id: String): String = "beta_egg_seen_$id"

    /** Full animation on a decoy's first find, plain feedback on repeats. */
    fun showFullDecoyAnimation(seenBefore: Boolean): Boolean = !seenBefore
}

fun isBetaHuntChannel(): Boolean = BuildConfig.CHANNEL == "beta"

/**
 * The one door every trigger walks through. Correct egg gets the full
 * scene every time; a decoy animates once per player, then goes plain.
 *
 * Scare families route here in one place (BetaEggHunt.scareStyles).
 */
@Composable
fun BetaEggOutcome(id: String, onDismiss: () -> Unit) {
    val candidate = BetaEggHunt.byId(id)
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    }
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
    // Debug always replays the full scene so the founder can judge it
    // more than once; the tester build keeps once-per-decoy.
    val fullScene = !candidate.correct && lateNightOpen &&
        (BuildConfig.DEBUG || BetaEggHunt.showFullDecoyAnimation(seenBefore))
    LaunchedEffect(id) {
        // The real egg counts as checked too (only decoy scenes were
        // marked before the countdown layer); a late-night door outside
        // its hours still does not.
        if (BetaEggBoardRules.shouldMarkSeen(candidate.correct, lateNightOpen)) {
            prefs.edit().putBoolean(BetaEggHunt.seenPref(id), true).apply()
        }
    }
    // First find of the real egg: scene first, claim dialog after it.
    // Repeats go straight back; the hunt card keeps the claim reachable.
    var claimAfterScene by remember(id) { mutableStateOf(false) }
    if (claimAfterScene) {
        BetaEggClaimDialog(onDismiss = onDismiss)
        return
    }

    when {
        candidate.correct -> TerminalFoxEggScene(
            onDismiss = { if (seenBefore) onDismiss() else claimAfterScene = true },
            claimNext = !seenBefore
        )
        !fullScene -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Hollow door") },
            text = { Text(candidate.wrongLine) },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("Back to the hunt") }
            }
        )
        id == "margin-fox" -> MarginFoxEggScene(onDismiss)
        id == "package-not-found" -> CatalogFoxEggScene(onDismiss)
        else -> {
            val accent = Color(candidate.accent)
            when (BetaEggHunt.styleOf(id)) {
                "over-tapped" -> OverTappedEggScene(candidate.title, candidate.wrongLine, accent, onDismiss)
                "late-night" -> LateNightEggScene(candidate.title, candidate.wrongLine, accent, onDismiss)
                "idle-stare" -> IdleStareEggScene(candidate.title, candidate.wrongLine, accent, onDismiss)
                else -> DecoyEggScene(candidate.title, candidate.wrongLine, accent, onDismiss)
            }
        }
    }
}

/**
 * Tap-count trigger for static text/art. Taps decay after three idle
 * seconds, so it takes deliberate knocking. Inert outside beta and
 * never attached to a control that already does something.
 */
@Composable
fun Modifier.betaEggTaps(id: String, tapsNeeded: Int): Modifier {
    if (!isBetaHuntChannel() || tapsNeeded <= 0) return this
    var taps by remember(id) { mutableIntStateOf(0) }
    var lastTapMs by remember(id) { mutableStateOf(0L) }
    var found by remember(id) { mutableStateOf(false) }
    if (found) BetaEggOutcome(id, onDismiss = { found = false })
    return this.clickable(
        interactionSource = remember(id) { MutableInteractionSource() },
        indication = null
    ) {
        val now = System.currentTimeMillis()
        taps = if (now - lastTapMs > 3000L) 1 else taps + 1
        lastTapMs = now
        if (taps >= tapsNeeded) {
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
        // notices. The tap count below also works, for impatient hunters.
        var idleFound by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(25_000)
            idleFound = true
        }
        if (idleFound) BetaEggOutcome(candidate.id, onDismiss = { idleFound = false })
    }
    return betaEggTaps(candidate.id, candidate.headerTaps)
}

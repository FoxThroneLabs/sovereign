package com.sovereign.app

import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import java.util.Calendar
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * January 2027 — "The Turning Year" — the doors' triggers.
 *
 * December's doors were mostly plain tap counts on the generic counter
 * ([betaEggTaps]); the founder hardened January's ("lets make em
 * harder"), so most of these are small state machines of their own:
 * rhythm, pace, grouping, patience, memory. The global rule changed
 * with them: tap counters now decay after 1.5 s idle (December: 3 s).
 * Every trigger ends at the same place December's did — [BetaEggOutcome]
 * — so the worker still judges every find and the payoff can never
 * disagree with the key. Nothing here knows which door is real.
 */

private fun janPrefs(context: Context) =
    context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)

/** Plain tap counter with January's 1.5 s decay, shared by the simple doors. */
@Composable
private fun Modifier.januaryTaps(id: String, need: Int, gate: () -> Boolean = { true }): Modifier {
    if (!isBetaHuntChannel() || need <= 0) return this
    var taps by remember(id) { mutableIntStateOf(0) }
    var lastTapMs by remember(id) { mutableLongStateOf(0L) }
    var found by remember(id) { mutableStateOf(false) }
    if (found) BetaEggOutcome(id, onDismiss = { found = false })
    return this.clickable(
        interactionSource = remember(id) { MutableInteractionSource() },
        indication = null
    ) {
        if (!gate()) return@clickable
        val now = System.currentTimeMillis()
        taps = if (now - lastTapMs > 1500L) 1 else taps + 1
        lastTapMs = now
        if (taps >= need) {
            taps = 0
            found = true
        }
    }
}

/** First Light: five taps on the Spirit Link header, only 00:00–00:15 local. */
@Composable
private fun Modifier.januaryFirstLightTaps(id: String): Modifier =
    januaryTaps(id, need = 5) {
        val cal = Calendar.getInstance()
        cal.get(Calendar.HOUR_OF_DAY) == 0 && cal.get(Calendar.MINUTE) < 15
    }

/** Twelve Grapes: twelve taps at a bell's pace — about one a second.
 *  A tap struck too fast chokes the count back to nothing. */
@Composable
private fun Modifier.januaryPacedTaps(id: String, need: Int): Modifier {
    if (!isBetaHuntChannel()) return this
    var chain by remember(id) { mutableIntStateOf(0) }
    var lastTapMs by remember(id) { mutableLongStateOf(0L) }
    var found by remember(id) { mutableStateOf(false) }
    if (found) BetaEggOutcome(id, onDismiss = { found = false })
    return this.clickable(
        interactionSource = remember(id) { MutableInteractionSource() },
        indication = null
    ) {
        val now = System.currentTimeMillis()
        val gap = now - lastTapMs
        chain = when {
            chain == 0 -> 1
            gap < 600L -> 0 // rushed the bell — it refuses to ring
            gap <= 2500L -> chain + 1
            else -> 1
        }
        lastTapMs = now
        if (chain >= need) {
            chain = 0
            found = true
        }
    }
}

/** The Toast: seven taps on the Throne header, tallied across visits.
 *  The count lives in prefs so it survives leaving the room; it needs
 *  taps from at least two separate visits and fades after one hour. */
@Composable
private fun Modifier.januaryToastTaps(id: String): Modifier {
    if (!isBetaHuntChannel()) return this
    val context = LocalContext.current
    val session = remember(id) { UUID.randomUUID().toString() }
    var found by remember(id) { mutableStateOf(false) }
    if (found) BetaEggOutcome(id, onDismiss = { found = false })
    return this.clickable(
        interactionSource = remember(id) { MutableInteractionSource() },
        indication = null
    ) {
        val prefs = janPrefs(context)
        val now = System.currentTimeMillis()
        var count = prefs.getInt("jan_toast_count", 0)
        var firstTs = prefs.getLong("jan_toast_first_ts", 0L)
        var visits = prefs.getStringSet("jan_toast_visits", emptySet())?.toSet() ?: emptySet()
        if (firstTs == 0L || now - firstTs > 3_600_000L) {
            count = 0
            firstTs = now
            visits = emptySet()
        }
        visits = visits + session
        count += 1
        if (count >= 7 && visits.size >= 2) {
            prefs.edit()
                .remove("jan_toast_count").remove("jan_toast_first_ts")
                .remove("jan_toast_visits").apply()
            found = true
        } else {
            prefs.edit()
                .putInt("jan_toast_count", count)
                .putLong("jan_toast_first_ts", firstTs)
                .putStringSet("jan_toast_visits", visits)
                .apply()
        }
    }
}

/** The Resolution: six taps on the Tools header, then stay in the room
 *  six seconds. Leaving early disposes the state — the fist opens again. */
@Composable
private fun Modifier.januaryResolutionTaps(id: String): Modifier {
    if (!isBetaHuntChannel()) return this
    var taps by remember(id) { mutableIntStateOf(0) }
    var lastTapMs by remember(id) { mutableLongStateOf(0L) }
    var armed by remember(id) { mutableStateOf(false) }
    var found by remember(id) { mutableStateOf(false) }
    if (armed && !found) {
        LaunchedEffect(armed) {
            delay(6_000)
            found = true
        }
    }
    if (found) {
        BetaEggOutcome(id, onDismiss = {
            // The hand opens again; otherwise the door would be back in six seconds.
            taps = 0
            armed = false
            found = false
        })
    }
    return this.clickable(
        interactionSource = remember(id) { MutableInteractionSource() },
        indication = null
    ) {
        if (armed) return@clickable
        val now = System.currentTimeMillis()
        taps = if (now - lastTapMs > 1500L) 1 else taps + 1
        lastTapMs = now
        if (taps >= 6) armed = true
    }
}

/**
 * TabHeader hook, January edition: a title either hides its registry
 * door or stays text. Mirrors December's [betaEggHeader] shape, routing
 * each header door to its own trigger. The Roadmap's door is not a tap
 * door at all — its idle trigger lives in the Roadmap screen itself
 * ([JanuaryBallDropTrigger]) — so its header stays plain text here.
 */
@Composable
fun Modifier.januaryEggHeader(title: String): Modifier {
    val candidate = BetaEggHunt.forHeader(title) ?: return this
    if (!isBetaHuntChannel()) return this
    return when (candidate.id) {
        "the-ball-drop" -> this
        "first-light" -> januaryFirstLightTaps(candidate.id)
        "twelve-grapes" -> januaryPacedTaps(candidate.id, need = 12)
        "the-toast" -> januaryToastTaps(candidate.id)
        "the-resolution" -> januaryResolutionTaps(candidate.id)
        else -> betaEggTaps(candidate.id)
    }
}

/**
 * The Countdown: ten taps on the hunt card, in rhythm with its falling
 * count. Each tap must land a beat after the last (a quarter second to
 * a second and a half); dawdling — or hammering — restarts the count.
 */
@Composable
fun Modifier.januaryCountdownDoor(): Modifier {
    val id = "the-countdown"
    if (!isBetaHuntChannel()) return this
    var chain by remember { mutableIntStateOf(0) }
    var lastTapMs by remember { mutableLongStateOf(0L) }
    var found by remember { mutableStateOf(false) }
    if (found) BetaEggOutcome(id, onDismiss = { found = false })
    return this.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null
    ) {
        val now = System.currentTimeMillis()
        val gap = now - lastTapMs
        chain = when {
            chain == 0 -> 1
            gap in 250L..1500L -> chain + 1
            else -> 1
        }
        lastTapMs = now
        if (chain >= 10) {
            chain = 0
            found = true
        }
    }
}

/**
 * Midnight Ledger: press the doors-left counter and hold it through
 * three slow pulses (2.7 s). The ring fills while the hold lasts;
 * letting go early closes the book and the count starts over.
 */
@Composable
fun Modifier.januaryMidnightLedger(): Modifier {
    val id = "midnight-ledger"
    if (!isBetaHuntChannel()) return this
    var progress by remember { mutableStateOf(0f) }
    var found by remember { mutableStateOf(false) }
    if (found) BetaEggOutcome(id, onDismiss = { found = false })
    return this
        .drawWithContent {
            drawContent()
            if (progress > 0f) {
                drawCircle(
                    color = Color(0xFFFBBF24).copy(alpha = 0.35f + 0.55f * progress),
                    radius = size.minDimension * (0.55f + 0.10f * progress),
                    style = Stroke(width = 3f + 3f * progress)
                )
            }
        }
        .pointerInput(id) {
            awaitPointerEventScope {
                while (true) {
                    val down = awaitPointerEvent(PointerEventPass.Initial)
                    if (down.type != PointerEventType.Press) continue
                    val start = System.currentTimeMillis()
                    var done = false
                    while (!done) {
                        val ev = withTimeoutOrNull(50) {
                            awaitPointerEvent(PointerEventPass.Initial)
                        }
                        val held = System.currentTimeMillis() - start
                        progress = (held / 2700f).coerceIn(0f, 1f)
                        if (ev != null && ev.type == PointerEventType.Release) done = true
                        if (held >= 2700L) {
                            found = true
                            done = true
                        }
                    }
                    progress = 0f
                }
            }
        }
}

/**
 * First Footing: nine knocks on the Vault lock in two groups — four,
 * a breath, five. Knocks inside a group land close together; the
 * breath between groups is a pause of one to four seconds. Any other
 * pattern is a stranger's knock and the count starts over.
 */
@Composable
fun Modifier.januaryFirstFooting(): Modifier {
    val id = "first-footing"
    if (!isBetaHuntChannel()) return this
    var group by remember { mutableIntStateOf(1) }
    var count by remember { mutableIntStateOf(0) }
    var lastTapMs by remember { mutableLongStateOf(0L) }
    var found by remember { mutableStateOf(false) }
    if (found) BetaEggOutcome(id, onDismiss = { found = false })
    return this.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null
    ) {
        val now = System.currentTimeMillis()
        val gap = now - lastTapMs
        when (group) {
            1 -> when {
                count == 0 -> count = 1
                gap <= 1000L -> {
                    count += 1
                    if (count > 4) count = 1 // five rapid knocks is not the guest's pattern
                }
                gap <= 4000L -> if (count == 4) {
                    group = 2
                    count = 1 // this knock, after the breath, opens the second group
                } else {
                    count = 1
                }
                else -> count = 1
            }
            else -> when {
                gap <= 1000L -> {
                    count += 1
                    if (count >= 5) {
                        group = 1
                        count = 0
                        found = true
                    }
                }
                else -> {
                    group = 1
                    count = 1
                }
            }
        }
        lastTapMs = now
    }
}

/**
 * The Ball Drop: stay on the Roadmap a full minute without scrolling.
 * Any scroll movement climbs the moment back up. (December's Roadmap
 * door used a flat 25 s composition timer; January's watches the
 * screen's own scroll state, per the approved trigger.)
 */
@Composable
fun JanuaryBallDropTrigger(scrollState: ScrollState) {
    if (!isBetaHuntChannel()) return
    var found by remember { mutableStateOf(false) }
    var lastValue by remember { mutableIntStateOf(scrollState.value) }
    var lastMoveMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(scrollState) {
        while (true) {
            delay(250)
            if (scrollState.value != lastValue) {
                lastValue = scrollState.value
                lastMoveMs = System.currentTimeMillis()
            } else if (!found && System.currentTimeMillis() - lastMoveMs >= 60_000L) {
                found = true
            }
        }
    }
    if (found) {
        BetaEggOutcome("the-ball-drop", onDismiss = {
            // The still minute starts over; otherwise the scene would be back at once.
            lastMoveMs = System.currentTimeMillis()
            found = false
        })
    }
}

/**
 * Last Year's Ghost: the Foxgate sequence — open the gate, close it,
 * open it again, then hold the fox. State lives in prefs because the
 * gate's sessions are separate compositions (and, as the power menu,
 * a separate activity). A re-open within five minutes of a close arms
 * her; the fox's long-press spends the arming, once.
 */
object JanuaryGhost {
    private const val KEY_LAST_CLOSE = "jan_ghost_last_close"
    private const val KEY_ARMED_AT = "jan_ghost_armed_at"
    private const val ARM_WINDOW_MS = 5 * 60_000L
    const val SCARE_SEEN_PREF = "jan_ghost_scare_seen"

    /** Called every time a Foxgate session composes. */
    fun noteOpened(context: Context) {
        val prefs = janPrefs(context)
        val lastClose = prefs.getLong(KEY_LAST_CLOSE, 0L)
        val now = System.currentTimeMillis()
        if (lastClose > 0L && now - lastClose <= ARM_WINDOW_MS) {
            prefs.edit().putLong(KEY_ARMED_AT, now).apply()
        }
    }

    /** Called every time a Foxgate session leaves. */
    fun noteClosed(context: Context) {
        janPrefs(context).edit()
            .putLong(KEY_LAST_CLOSE, System.currentTimeMillis()).apply()
    }

    /** The fox was held. True when she was waiting (armed and fresh). */
    fun tryFoxLongPress(context: Context): Boolean {
        val prefs = janPrefs(context)
        val armedAt = prefs.getLong(KEY_ARMED_AT, 0L)
        if (armedAt <= 0L) return false
        if (System.currentTimeMillis() - armedAt > ARM_WINDOW_MS) return false
        prefs.edit().remove(KEY_ARMED_AT).apply()
        return true
    }

    fun scareSeen(context: Context): Boolean =
        janPrefs(context).getBoolean(SCARE_SEEN_PREF, false)

    fun markScareSeen(context: Context) {
        janPrefs(context).edit().putBoolean(SCARE_SEEN_PREF, true).apply()
    }
}

/**
 * The Fresh Page: the Riddlebook margin sequence. Five taps on the
 * margin wake the page (stage 1); opening the book itself turns it
 * (stage 2); one more tap back on the margin begins the fresh page.
 */
object JanuaryFreshPage {
    private const val KEY_STAGE = "jan_freshpage_stage"

    fun stage(context: Context): Int = janPrefs(context).getInt(KEY_STAGE, 0)

    fun setStage(context: Context, stage: Int) {
        janPrefs(context).edit().putInt(KEY_STAGE, stage).apply()
    }

    /** The book was opened: a turned page, if the margin was woken first. */
    fun noteBookOpened(context: Context) {
        if (stage(context) == 1) setStage(context, 2)
    }
}

/**
 * Year One: the store search hook, modeled on December's [CatalogFoxEgg].
 * Only short plain phrases are sent to the worker, and only once the
 * hunter has knocked on at least one other door — the store ignores
 * empty hands. The worker decides whether the phrase is the answer.
 */
@Composable
fun JanuaryYearOneEgg(query: String) {
    if (!isBetaHuntChannel()) return
    val context = LocalContext.current
    var verdict by remember { mutableStateOf<BetaHuntRemote.Verdict?>(null) }
    var dismissedQuery by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(query) {
        verdict = null
        if (!BetaHuntRemote.isSendablePhrase(query) || query == dismissedQuery) {
            return@LaunchedEffect
        }
        val prefs = janPrefs(context)
        val knockedElsewhere = BetaEggHunt.candidates.any {
            it.id != "year-one" && prefs.getBoolean(BetaEggHunt.seenPref(it.id), false)
        }
        if (!knockedElsewhere) return@LaunchedEffect
        delay(600) // let typing settle before asking
        val v = BetaHuntRemote.judge(context, "year-one", query)
        if (v == BetaHuntRemote.Verdict.EGG || v == BetaHuntRemote.Verdict.DECOY) {
            verdict = v
        }
    }
    verdict?.let { v ->
        BetaEggOutcome(
            id = "year-one",
            secret = null,
            preResolved = v,
            onDismiss = {
                verdict = null
                dismissedQuery = query
            }
        )
    }
}

/** Midnight: the terminal door is open only in the midnight hour —
 *  the word works when it's true. Before it, the word is just a word
 *  and runs as a normal command, never judged. */
object JanuaryMidnight {
    fun isOpenNow(): Boolean =
        Calendar.getInstance().get(Calendar.HOUR_OF_DAY) == 0
}

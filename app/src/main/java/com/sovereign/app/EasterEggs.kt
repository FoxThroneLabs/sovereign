package com.sovereign.app

import androidx.compose.ui.res.stringResource
import android.content.Context
import android.speech.tts.TextToSpeech
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Sovereign easter eggs — decided 2026-10-21, built the same night.
 *
 * EGG 1 — The Winking Fox: drop [WinkingFoxEgg] into the Settings tab's
 * About card. Seven taps wake the fox (toast + the line). Seven more
 * (14 total) and the fox speaks the line out loud. Nobody finds it unless
 * they go tapping the mascot like it owes them money.
 *
 * EGG 2 — Sage's Secret: [sovereignEggReply] intercepts one exact question
 * before any provider is called. Hook (one line, top of SageAI.askSage's
 * withContext block):
 *     sovereignEggReply(prompt)?.let { return@withContext it }
 * Asking Sage "who is Anon?" answers locally with the lore — no API key,
 * no network, works in airplane mode, which is exactly how a secret
 * should behave.
 */

// ---------------------------------------------------------------------------
// Egg 2 — Sage's Secret
// ---------------------------------------------------------------------------

private val ANON_LORE get() =
    tr(R.string.eem_anon_that_s_the_fox_behind)

fun sovereignEggReply(prompt: String): String? {
    // Beta hunt: suppressed so testers never find a sixteenth egg
    // outside the fifteen doors (BetaEggHunt.kt). Public unchanged.
    if (isBetaHuntChannel()) return null
    val normalized = prompt.lowercase().trim().trimEnd('?', '!', '.')
    return when (normalized) {
        "who is anon", "who's anon", "whos anon", "who is prince anon" -> ANON_LORE
        else -> null
    }
}

// ---------------------------------------------------------------------------
// Egg 1 — The Winking Fox
// ---------------------------------------------------------------------------

private const val FOX_LINE = "Your phone, your rules. — A."

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WinkingFoxEgg(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var taps by remember { mutableIntStateOf(0) }
    var awakened by remember { mutableStateOf(false) }
    var betaDoor by remember { mutableStateOf(false) }
    if (betaDoor) BetaEggOutcome("baby-new-year", onDismiss = { betaDoor = false })

    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(Unit) {
        val engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
            }
        }
        tts = engine
        onDispose { engine.shutdown() }
    }

    val scale by animateFloatAsState(
        targetValue = if (awakened) 1.3f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "foxScale"
    )

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (awakened) "😉🦊" else "🦊",
            fontSize = 64.sp,
            modifier = Modifier
                .scale(scale)
                .combinedClickable(
                    onClick = {
                        if (isBetaHuntChannel()) {
                            // January door (Baby New Year): six taps wake
                            // him; the seventh greeting is a long-press,
                            // not a tap. A seventh tap starts over.
                            taps = if (taps >= 6) 1 else taps + 1
                            return@combinedClickable
                        }
                        taps++
                        when {
                            taps == 7 -> {
                                awakened = true
                                Toast.makeText(context, FOX_LINE, Toast.LENGTH_LONG).show()
                            }
                            taps > 7 && taps % 7 == 0 -> {
                                tts?.speak(FOX_LINE, TextToSpeech.QUEUE_FLUSH, null, "fox-egg")
                                Toast.makeText(context, context.getString(R.string.the_fox_speaks), Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onLongClick = {
                        if (isBetaHuntChannel() && taps >= 6) {
                            taps = 0
                            betaDoor = true
                        }
                    }
                )
        )
        if (awakened) {
            Text(
                text = FOX_LINE,
                fontStyle = FontStyle.Italic
            )
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════
// EASTER EGGS TRIO — decided 2026-10-24
//   Egg A: Court Summons — 9 taps on the Home mascot
//   Egg B: Lineage Erasure — long-press the Home mascot
//   Egg C: Sleeping Fox — Idle View, 3 AM hour only
// (Imports merged into the file header 2026-10-24 — Kotlin imports are
// only legal at the top of the file.)
// ═══════════════════════════════════════════════════════════════════════════

// ---------------------------------------------------------------------------
// Eggs A + B — The Mascot: Court Summons (9 taps) & Lineage Erasure (long-press)
// Hook: the Home header fox Image becomes MascotEggs(rooted = rootGood).
// Taps decay after 3 s idle so the count means "nine deliberate taps".
// ---------------------------------------------------------------------------

private val COURT_VERDICT_ROOTED get() =
    tr(R.string.eem_the_divine_court_has_reviewed_this_2)

private val COURT_VERDICT_UNROOTED get() =
    tr(R.string.eem_the_divine_court_has_reviewed_this)

private val ERASURE_LINE: String get() = tr(R.string.auto_target_held_no_legacies_worth_erasing)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MascotEggs(rooted: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view = LocalView.current
    var taps by remember { mutableIntStateOf(0) }
    var lastTapMs by remember { mutableStateOf(0L) }
    var courtInSession by remember { mutableStateOf(false) }
    var erasing by remember { mutableStateOf(false) }
    var betaDoor by remember { mutableStateOf<String?>(null) }
    betaDoor?.let { id -> BetaEggOutcome(id, onDismiss = { betaDoor = null }) }

    // January doors on the mascot. Fireworks: one tap, then touch
    // nothing for ten seconds — a second tap kills it. Auld Lang Syne:
    // long-press, release, long-press again inside four seconds.
    var fireworksWait by remember { mutableStateOf(false) }
    var fireworksFound by remember { mutableStateOf(false) }
    var lastLongPressMs by remember { mutableStateOf(0L) }
    if (fireworksWait) {
        LaunchedEffect(fireworksWait) {
            delay(10_000)
            fireworksFound = true
            fireworksWait = false
        }
    }
    if (fireworksFound) {
        BetaEggOutcome("fireworks", onDismiss = { fireworksFound = false })
    }

    Box(
        modifier = modifier.combinedClickable(
            onClick = {
                if (isBetaHuntChannel()) {
                    fireworksWait = !fireworksWait
                } else {
                    val now = System.currentTimeMillis()
                    taps = if (now - lastTapMs > 3000L) 1 else taps + 1
                    lastTapMs = now
                    if (taps >= 9) {
                        taps = 0
                        courtInSession = true
                    }
                }
            },
            onLongClick = {
                if (isBetaHuntChannel()) {
                    val now = System.currentTimeMillis()
                    if (lastLongPressMs > 0L && now - lastLongPressMs <= 4000L) {
                        lastLongPressMs = 0L
                        betaDoor = "auld-lang-syne"
                    } else {
                        lastLongPressMs = now
                    }
                } else {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    erasing = true
                }
            }
        ),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.fox_logo),
            contentDescription = "Sovereign Fox Logo",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }

    if (courtInSession) {
        AlertDialog(
            onDismissRequest = { courtInSession = false },
            title = { Text(stringResource(R.string.the_divine_court_convenes)) },
            text = { Text(if (rooted) COURT_VERDICT_ROOTED else COURT_VERDICT_UNROOTED) },
            confirmButton = {
                TextButton(onClick = { courtInSession = false }) { Text(stringResource(R.string.adjourn)) }
            }
        )
    }

    if (erasing) {
        Dialog(
            onDismissRequest = { },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            LaunchedEffect(Unit) {
                delay(1700)
                erasing = false
                Toast.makeText(context, ERASURE_LINE, Toast.LENGTH_LONG).show()
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.lineage_erasure),
                    color = Color(0xFFFF2A6D),
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 4.sp
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Egg C — The Sleeping Fox: shows only while Idle View has hidden the UI
// AND the local hour is 3 AM. Hook: rendered before the main scaffold's
// AnimatedVisibility under `if (!uiVisible)`.
// ---------------------------------------------------------------------------

@Composable
fun SleepingFoxIdleEgg() {
    // Beta hunt: suppressed in beta only; see BetaEggHunt.kt.
    if (isBetaHuntChannel()) return
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    if (hour != 3) return
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        Toast.makeText(
            context,
            context.getString(R.string.even_sovereigns_rest_the_court_reconvenes_at_daw),
            Toast.LENGTH_LONG
        ).show()
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = stringResource(R.string.str_4), fontSize = 72.sp)
            Text(
                text = stringResource(R.string.the_court_is_in_recess),
                color = Color.White.copy(alpha = 0.75f),
                fontStyle = FontStyle.Italic,
                fontSize = 15.sp
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Beta eggs + banner — founder request 2026-12-10, Debug first.
// Three harmless, zero-root eggs. No shell, network, permissions, or
// state changes beyond remembering that the banner was dismissed.
// ---------------------------------------------------------------------------

object BetaEggRules {
    const val BANNER_DISMISSED_PREF = "beta_egg_banner_dismissed_v2"

    fun shouldShowBanner(channel: String, dismissed: Boolean): Boolean =
        (channel == "beta" || channel == "public") && !dismissed

    // Typed answers are no longer on the phone: the worker judges every
    // attempt (see [BetaHuntRemote]). The terminal and the catalog search
    // send their typed text there through a tight local gate.
}

// Payoffs live in BetaEggAnimations.kt: v1 plain dialogs were rejected
// by the founder the same day ("we should add some animations too").

/**
 * One-time beta announcement. Beta-channel only, so it appears in Debug
 * for the founder's judgment and never in public. Dismissal is local and
 * permanent for this banner version; it reveals no locations or count.
 */
@Composable
fun BetaEggBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var dismissed by remember {
        mutableStateOf(prefs.getBoolean(BetaEggRules.BANNER_DISMISSED_PREF, false))
    }
    if (!BetaEggRules.shouldShowBanner(BuildConfig.CHANNEL, dismissed)) return

    val theme = currentTheme()
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = theme.opaqueCardFill()),
        shape = RoundedCornerShape(theme.cardRadius),
        border = BorderStroke(1.dp, theme.accent)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = stringResource(R.string.str_5), fontSize = 24.sp)
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.the_hunt_is_on),
                    color = theme.bodyText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.s_15_doors_are_scattered_around_sovereign_only_o),
                    color = theme.mutedText,
                    fontSize = 12.sp
                )
            }
            TextButton(onClick = {
                prefs.edit().putBoolean(BetaEggRules.BANNER_DISMISSED_PREF, true).apply()
                dismissed = true
            }) { Text(stringResource(R.string.got_it)) }
        }
    }
}

@Composable
fun TerminalFoxEggDialog(onDismiss: () -> Unit) {
    // The terminal already confirmed this is the egg with the worker, so
    // show the win scene directly rather than asking again.
    BetaEggOutcome(
        id = "terminal-fox",
        secret = null,
        preResolved = BetaHuntRemote.Verdict.EGG,
        onDismiss = onDismiss
    )
}

/** The Riddlebook's ordinary description, with a fox asleep in its margin. */
@Composable
fun RiddlebookMarginEggDescription() {
    val context = LocalContext.current
    var taps by remember { mutableIntStateOf(0) }
    var lastTapMs by remember { mutableStateOf(0L) }
    var found by remember { mutableStateOf(false) }
    Text(
        text = if (isBetaHuntChannel()) {
            tr(R.string.eem_the_egg_hunter_s_companion_fifteen)
        } else {
            tr(R.string.eem_the_egg_hunter_s_companion_one)
        },
        color = Color.Gray,
        fontSize = 13.sp,
        modifier = Modifier.clickable {
            if (!isBetaHuntChannel()) return@clickable
            // January door (The Fresh Page): five taps wake the margin,
            // opening the book turns the page, one more tap begins it.
            // The stage lives in prefs — the sequence spans screens.
            if (JanuaryFreshPage.stage(context) == 2) {
                JanuaryFreshPage.setStage(context, 0)
                found = true
                return@clickable
            }
            val now = System.currentTimeMillis()
            taps = if (now - lastTapMs > 1500L) 1 else taps + 1
            lastTapMs = now
            val need = BetaHuntKey.tapsFor("the-fresh-page")
            if (need > 0 && taps >= need) {
                taps = 0
                if (JanuaryFreshPage.stage(context) == 0) {
                    JanuaryFreshPage.setStage(context, 1)
                }
            }
        }
    )
    if (found) {
        BetaEggOutcome("the-fresh-page", onDismiss = { found = false })
    }
}

/** A catalog entry that was never published. */
@Composable
fun CatalogFoxEgg(query: String) {
    if (!isBetaHuntChannel()) return
    val context = LocalContext.current
    var shown by remember { mutableStateOf(false) }
    var dismissedQuery by remember { mutableStateOf<String?>(null) }
    // Only short plain phrases are sent to the worker; ordinary or long
    // searches never leave the phone. The worker decides if it matches.
    LaunchedEffect(query) {
        shown = false
        if (!BetaHuntRemote.isSendablePhrase(query) || query == dismissedQuery) {
            return@LaunchedEffect
        }
        delay(600) // let typing settle before asking
        if (BetaHuntRemote.judge(context, "package-not-found", query) ==
            BetaHuntRemote.Verdict.DECOY
        ) {
            shown = true
        }
    }
    if (shown) {
        BetaEggOutcome(
            id = "package-not-found",
            secret = null,
            preResolved = BetaHuntRemote.Verdict.DECOY,
            onDismiss = {
                shown = false
                dismissedQuery = query
            }
        )
    }
}

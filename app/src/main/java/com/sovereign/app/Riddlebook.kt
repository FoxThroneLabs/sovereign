package com.sovereign.app

import androidx.compose.ui.res.stringResource
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The Riddlebook — Sovereign's first Foxlink module (Dec 8, 2026).
 *
 * A UNIVERSAL reader, not a hardcoded book (founder's design): riddle
 * packs are pure DATA, keyed by egg-set ID. The app holds the current
 * set's pack and renders any set — any number of entries, three hint
 * tiers each (Whisper -> Riddle -> Nudge, unlocked in order). The last
 * tier still never states the answer; the book is a companion, not a
 * walkthrough.
 *
 * Pack sources, freshest match wins:
 *  1. The module catalog feed (sovereign-modules repo.json, the same
 *     catalog the Module Store reads) — a pack for the live set can
 *     drop in as data, with NO app update.
 *  2. The on-device cache of the last feed pack.
 *  3. The pack bundled with the app (offline / initial fallback).
 * If NO pack matches the live set, the book honestly shows a "pages
 * being written" state — it never prints stale riddles for a retired
 * set.
 *
 * The pack ships NO triggers, sequences, or solutions in any form;
 * clue text is written from the eggs' names and themes only. Progress
 * (found marks) is self-reported — the app keeps no found-flag store
 * for eggs, and the UI says so.
 *
 * Zero root: bundled/feed data + local progress, living in the
 * Modules tab. Nothing here touches the root module engine.
 */

enum class HintTier(private val labelRes: Int) {
    WHISPER(R.string.rb_tier_whisper),
    RIDDLE(R.string.rb_tier_riddle),
    NUDGE(R.string.rb_tier_nudge);

    /** Display name in the current app language. */
    val label: String get() = tr(labelRes)
}

data class RiddleEntry(
    val id: String,
    val eggName: String,
    val whisper: String,
    val riddle: String,
    val nudge: String
) {
    fun textFor(tier: HintTier): String = when (tier) {
        HintTier.WHISPER -> whisper
        HintTier.RIDDLE -> riddle
        HintTier.NUDGE -> nudge
    }
}

data class RiddlePack(
    val id: String,
    val setId: String,
    val version: Int,
    val title: String,
    val setLabel: String,
    val entries: List<RiddleEntry>
) {
    /** Identity of this exact edition, for seen/banner bookkeeping. */
    val editionKey: String get() = "$id@$version"
}

/** The egg set that is live in this build of the app. Egg sets ship
 *  WITH the app (the eggs live in the app), so this constant changes
 *  only when a rotation ships — and the matching pack can then arrive
 *  as data through the feed, with no further app update. */
object RiddlebookSets {
    const val CURRENT_SET_ID: String = "set-2027-01"
}

/** Parses the pack JSON format (the same file published as the
 *  module's pack.json):
 *    {"pack": {"id","set_id","version","title","set_label","lane"},
 *     "riddles": [{"id","egg","whisper","riddle","nudge"}, ...]}
 *  Returns null on anything malformed — a bad pack is no pack. */
object RiddlePackParser {
    fun parse(json: String): RiddlePack? {
        return try {
        val root = JSONObject(json)
        val meta = root.optJSONObject("pack") ?: return null
        val id = meta.optString("id", "").trim()
        val setId = meta.optString("set_id", "").trim()
        val title = meta.optString("title", "").trim()
        if (id.isEmpty() || setId.isEmpty() || title.isEmpty()) return null
        val setLabel = meta.optString(
            "set_label",
            meta.optString("set", "")
        ).trim()
        val version = meta.optInt("version", 1)
        val array = root.optJSONArray("riddles") ?: return null
        if (array.length() == 0) return null
        val entries = mutableListOf<RiddleEntry>()
        val seenIds = mutableSetOf<String>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: return null
            val entry = RiddleEntry(
                id = item.optString("id", "").trim(),
                eggName = item.optString("egg", "").trim(),
                whisper = item.optString("whisper", "").trim(),
                riddle = item.optString("riddle", "").trim(),
                nudge = item.optString("nudge", "").trim()
            )
            if (entry.id.isEmpty() || entry.eggName.isEmpty() ||
                entry.whisper.isEmpty() || entry.riddle.isEmpty() ||
                entry.nudge.isEmpty() || !seenIds.add(entry.id)
            ) return null
            entries.add(entry)
        }
        RiddlePack(id, setId, version, title, setLabel, entries)
        } catch (e: Exception) {
            null
        }
    }
}

/** The pack bundled with the app — the offline / initial fallback.
 *  Parsed through the exact same path as feed packs, so there is one
 *  format and one parser, never two. */
object RiddlebookPacks {
    const val BUNDLED_JSON: String = """{"pack":{"id":"first-set","lane":"foxlink","set_id":"set-2027-01","set_label":"The five who were here first","title":"The First Set","version":1},"riddles":[{"egg":"Winking Fox","id":"winking-fox","nudge":"Friends don't knock once and wander off. Keep greeting him, warmly and more than seems polite, and watch his face while you do. One of his eyes has a secret.","riddle":"Don't go digging through the deep menus for this one. Stay with the fox himself — his own face, on his own doorstep. Strangers tap once and leave; the wink is for visitors who greet him like they mean it.","whisper":"The fox sees everyone who walks into his house. Almost nobody ever sees him back."},{"egg":"Sage's Secret","id":"sages-secret","nudge":"Ask after the fox himself, plainly, the way you'd ask a friend about her family. She knows him better than she usually lets on — and she likes being asked properly.","riddle":"Don't ask the Sage about your phone — she'll talk settings all day. Ask her about the house instead: who built it, who haunts it, whose face is on the door. Her secret isn't a fact. It's a name.","whisper":"The Sage answers a thousand questions a day, and enjoys it. There is one subject she keeps behind her teeth."},{"egg":"Court Summons","id":"court-summons","nudge":"Somewhere in this house is a document with weight to it. Documents reward the patient: open the solemn pages and read like it matters, all the way down. Summonses are served to those who linger over paper.","riddle":"A summons is a legal thing, and legal things live in paperwork. Every house keeps fine print nobody reads — the solemn pages, the terms, the record of who agreed to what. The court hides where the reading is driest.","whisper":"Some doors you knock on. This one knocks on you."},{"egg":"Lineage Erasure","id":"lineage-erasure","nudge":"Genealogies live where the house remembers itself: its history, its versions, its what's-new and what's-gone. Visit the remembering places — and don't be gentle with the record. Some lines only vanish for the persistent.","riddle":"Look backward, not forward — to old names, old versions, the record of what this house used to be. An erasure isn't a place you find. It's what happens to a line that's been struck through once too often.","whisper":"Every house keeps a family record. One page of this one keeps going missing."},{"egg":"Sleeping Fox","id":"sleeping-fox","nudge":"Settle somewhere the fox's face can see you, and simply stay. Longer than feels reasonable. Sleep is slow magic, and it never performs for a fidgeting audience.","riddle":"Put your thumbs away for this one. The fox sleeps when the house goes quiet — no tapping, no swiping, no hurrying him along. This egg belongs to the patient and the perfectly still.","whisper":"Shh. Not every secret in this house is awake."}]}"""

    fun bundled(): RiddlePack? = RiddlePackParser.parse(BUNDLED_JSON)

    // Beta hunt pages: themes and families only, never triggers or which door is real.
    // Entry ids carry the month: what a hunter opened or ticked is saved by id.
    const val BETA_JSON: String = """{"pack":{"id":"january-turning-year","lane":"foxlink","set_id":"set-2027-01","set_label":"Fifteen doors, one real egg","title":"The Turning Year","version":99},"riddles":[{"id":"2027-01-door-01","egg":"The Countdown","whisper":"The year ends the way it began: by counting.","riddle":"A number in this house is always falling. Keep pace with its fall ten times before it slips away; hesitate, and it starts its fall again.","nudge":"Falling numbers are a small family. Rhythm opens this one — but a kept rhythm proves nothing by itself."},{"id":"2027-01-door-02","egg":"Auld Lang Syne","whisper":"Old friends are not greeted once.","riddle":"Hold the oldest face in the house until it knows you mean it. Let go. Then hold it again — some greetings take two.","nudge":"A hold is not a knock. Doors that answer holding form one family; learn one and the rest get easier to cross off."},{"id":"2027-01-door-03","egg":"The Ball Drop","whisper":"Some things only fall for an audience.","riddle":"A room that maps the road ahead hides a drop. Stand still in it, hands quiet, a full minute — move, and the moment climbs back up.","nudge":"Patience doors reward the hunter who stops performing. Stillness alone is not proof of the real egg."},{"id":"2027-01-door-04","egg":"Fireworks","whisper":"The loudest door is the one everyone passes.","riddle":"Touch the house's own face once — once — then prove you can leave it alone. Ten seconds of restraint is the whole key; a second touch locks it.","nudge":"Restraint is a rare key. If a door punishes eagerness, suspect it of hiding something — or of hiding nothing, loudly."},{"id":"2027-01-door-05","egg":"First Footing","whisper":"A threshold knows its own knock.","riddle":"At the guarded door, knock like a guest who knows the house: four, a breath, five. All nine at once is a stranger's knock.","nudge":"Guarded doors are a family. A pattern opens this one; patterns can be learned, and crossed off together."},{"id":"2027-01-door-06","egg":"Baby New Year","whisper":"New things begin quietly.","riddle":"The small fox in the house of settings counts to seven — but the seventh is not a tap. The seventh is a stay.","nudge":"Count-and-hold is one trick wearing two coats. Compare the counting doors before you crown one."},{"id":"2027-01-door-07","egg":"First Light","whisper":"Dawn has a doorstep fifteen minutes wide.","riddle":"A link between rooms wakes before the house does. Knock five times in the first quarter of the first hour, or wait another day for the light.","nudge":"Two doors in this set borrow the night. Do not let the first night door speak for the second."},{"id":"2027-01-door-08","egg":"Last Year's Ghost","whisper":"The past only visits twice.","riddle":"Call the house's power, send it away, and call it again. On the second visit, hold the fox and do not let go — something has been waiting to be seen.","nudge":"The haunted door is exactly what it claims to be. That is not the same as saying it is the real one."},{"id":"2027-01-door-09","egg":"Twelve Grapes","whisper":"Twelve bells, twelve bites of luck.","riddle":"The name over the machinery room wants a bell's pace: twelve strikes, one a second. Rush the bells and they refuse to ring.","nudge":"Pace is a lock like any other. The measured doors can be eliminated as a family — measure them all."},{"id":"2027-01-door-10","egg":"The Toast","whisper":"A toast is finished when it's finished.","riddle":"The crown's heading counts your taps and remembers them — leave, live your life, return, and finish the seven within the hour. Majesty keeps the tally; time erases it.","nudge":"A door that remembers is rare. Memory is a clue to a family, never proof of the egg."},{"id":"2027-01-door-11","egg":"The Resolution","whisper":"A fist closes slowly.","riddle":"Six taps on the workshop's name, then stand in the room and let six seconds close around you. Walk out early and the hand opens again.","nudge":"Tap-and-stay is a cousin of count-and-hold. Cousins get crossed off together."},{"id":"2027-01-door-12","egg":"The Fresh Page","whisper":"Every book hides a blank page.","riddle":"Tap the margin where the author walks, five times. Then truly turn a page — open any door in this book — come back, and tap once more to begin the fresh page.","nudge":"Paper doors are hollow as often as not. The book will not choose for you."},{"id":"2027-01-door-13","egg":"Midnight Ledger","whisper":"The record keeps itself.","riddle":"Hold the number that counts what remains, and keep holding through three slow heartbeats. Let go between beats and the record closes.","nudge":"A long hold is a signature. Doors that want signatures form a family — sign them all before you trust one."},{"id":"2027-01-door-14","egg":"Year One","whisper":"No audience is granted to empty hands.","riddle":"Ask the store for the year everything begins — by its exact name. But the store answers only hunters who have already knocked somewhere else first.","nudge":"Word-doors are a small family, but not every answer is the egg. Compare them before you celebrate."},{"id":"2027-01-door-15","egg":"Midnight","whisper":"One room listens for the hour's own name.","riddle":"Where commands are given, speak the exact hour — but only once the hour itself has arrived. Before midnight, the word is just a word.","nudge":"Word-doors must be compared: one asks a catalogue, another gives an order, and one waits for its hour. The book will not choose for you."}]}"""

    fun betaBundled(): RiddlePack? = RiddlePackParser.parse(BETA_JSON)
}

/** Pack matching, pure and unit-tested: among all candidate packs,
 *  the book serves the highest-version pack whose set ID is the live
 *  set. No match -> null -> the "pages being written" state. */
object RiddlebookResolver {
    fun resolve(currentSetId: String, candidates: List<RiddlePack>): RiddlePack? =
        candidates
            .filter { it.setId == currentSetId }
            .maxByOrNull { it.version }
}

/** Pure tier-unlock rules, unit-tested.
 *  State per egg = the highest tier ordinal the player has opened
 *  (-1 = none yet). Whisper is always openable; each later tier
 *  unlocks once the tier before it has been opened. */
object RiddlebookRules {
    const val NONE_OPENED: Int = -1

    fun isUnlocked(tier: HintTier, highestOpened: Int): Boolean =
        tier.ordinal == 0 || highestOpened >= tier.ordinal - 1

    fun isOpened(tier: HintTier, highestOpened: Int): Boolean =
        highestOpened >= tier.ordinal

    /** Opening a locked tier changes nothing; opening an unlocked one
     *  advances the state to at least that tier. */
    fun openTier(highestOpened: Int, tier: HintTier): Int =
        if (isUnlocked(tier, highestOpened)) maxOf(highestOpened, tier.ordinal) else highestOpened

    fun lockedReason(tier: HintTier): String = when (tier) {
        HintTier.WHISPER -> ""
        HintTier.RIDDLE -> tr(R.string.rb_open_the_whisper_first)
        HintTier.NUDGE -> tr(R.string.rb_open_the_riddle_first)
    }
}

/** Local-only progress: tiers opened and found marks, keyed by egg
 *  ID so they survive pack editions. Found state is self-reported —
 *  the app keeps no found-flag store for eggs — and the UI says so,
 *  honestly. */
object RiddlebookProgress {
    private const val PREFS = "riddlebook_progress"
    private const val SEEN_PACK_KEY = "seen_pack_edition"

    private fun openedKey(entryId: String) = "opened_$entryId"
    private fun foundKey(entryId: String) = "found_$entryId"

    fun highestOpened(context: Context, entryId: String): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(openedKey(entryId), RiddlebookRules.NONE_OPENED)

    fun recordOpened(context: Context, entryId: String, highest: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(openedKey(entryId), highest).apply()
    }

    fun isFound(context: Context, entryId: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(foundKey(entryId), false)

    fun setFound(context: Context, entryId: String, found: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(foundKey(entryId), found).apply()
    }

    fun seenEdition(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(SEEN_PACK_KEY, null)

    fun markEditionSeen(context: Context, editionKey: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SEEN_PACK_KEY, editionKey).apply()
    }
}

/** Feed + cache plumbing. The feed is the module catalog the Module
 *  Store already reads (sovereign-modules repo.json): the entry with
 *  id "riddlebook" carries the pack JSON at its update_url. A fetched
 *  pack is cached on-device; every failure falls back silently to the
 *  cache, then the bundled pack. */
object RiddlebookRepository {
    private const val CATALOG_URL =
        "https://raw.githubusercontent.com/FoxThroneLabs/sovereign-modules/main/repo.json"
    private const val MODULE_ID = "riddlebook"
    private const val CACHE_FILE = "riddlebook-pack-cache.json"

    private fun cacheFile(context: Context): File =
        File(context.filesDir, CACHE_FILE)

    fun cachedPack(context: Context): RiddlePack? = try {
        val file = cacheFile(context)
        if (file.exists()) RiddlePackParser.parse(file.readText()) else null
    } catch (e: Exception) {
        null
    }

    /** Everything already on the device: last feed pack + bundled. */
    fun localCandidates(context: Context): List<RiddlePack> =
        if (isBetaHuntChannel()) listOfNotNull(RiddlebookPacks.betaBundled())
        else listOfNotNull(cachedPack(context), RiddlebookPacks.bundled())

    /** Downloads the catalog, finds the Riddlebook entry, downloads
     *  its pack, caches it, and returns it. Null on any failure —
     *  offline is a normal state for this book. */
    suspend fun refreshFromFeed(context: Context): RiddlePack? =
        withContext(Dispatchers.IO) {
            try {
                val catalog = fetchText(CATALOG_URL) ?: return@withContext null
                val packUrl = catalogPackUrl(catalog) ?: return@withContext null
                val packJson = fetchText(packUrl) ?: return@withContext null
                val pack = RiddlePackParser.parse(packJson) ?: return@withContext null
                try {
                    cacheFile(context).writeText(packJson)
                } catch (e: Exception) {
                    // Caching is best-effort; the pack still serves.
                }
                pack
            } catch (e: Exception) {
                null
            }
        }

    /** Pure catalog scan, unit-tested: the pack URL of the catalog's
     *  Riddlebook entry (update_url preferred; a .json zip_url is
     *  accepted). The parser reads only the keys it needs, so extra
     *  catalog fields (lane, version_code, ...) ride along freely. */
    fun catalogPackUrl(catalogJson: String): String? {
        return try {
        val root = JSONObject(catalogJson)
        val array = root.optJSONArray("modules") ?: return null
        var found: String? = null
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            if (item.optString("id", "") != MODULE_ID) continue
            val updateUrl = item.optString("update_url", "").trim()
            val zipUrl = item.optString("zip_url", "").trim()
            found = when {
                updateUrl.isNotEmpty() -> updateUrl
                zipUrl.endsWith(".json") -> zipUrl
                else -> null
            }
        }
        found
        } catch (e: Exception) {
            null
        }
    }

    private fun fetchText(url: String): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "SovereignApp")
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            if (connection.responseCode != 200) null
            else connection.inputStream.bufferedReader().readText()
        } finally {
            connection.disconnect()
        }
    }
}

/** Modules-tab section: the entry card, the book itself when open, or
 *  the honest empty state when no pack matches the live set yet.
 *  A pack edition the player hasn't opened yet announces itself on
 *  the card with a Whisper-tier teaser only — never Riddle or Nudge
 *  text. */
@Composable
fun RiddlebookSection() {
    val context = LocalContext.current
    var pack by remember { mutableStateOf<RiddlePack?>(null) }
    var resolved by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var seenEdition by remember { mutableStateOf(RiddlebookProgress.seenEdition(context)) }

    LaunchedEffect(Unit) {
        val local = withContext(Dispatchers.IO) {
            RiddlebookRepository.localCandidates(context)
        }
        pack = RiddlebookResolver.resolve(RiddlebookSets.CURRENT_SET_ID, local)
        resolved = true
        val feed = if (isBetaHuntChannel()) null else RiddlebookRepository.refreshFromFeed(context)
        if (feed != null) {
            pack = RiddlebookResolver.resolve(
                RiddlebookSets.CURRENT_SET_ID,
                local + feed
            )
        }
    }

    val currentPack = pack
    // Same beta countdowns as Events; renders nothing in public.
    BetaEggHuntProgressCard()
    when {
        !resolved -> {
            Text(stringResource(R.string.opening_the_riddlebook), color = Color.Gray, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(16.dp))
        }
        currentPack == null -> {
            InfoCard(stringResource(R.string.lbl_the_riddlebook)) {
                Text(
                    tr(R.string.rim_this_set_s_pages_are_still),
                    color = Color.Gray, fontSize = 13.sp
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
        open -> {
            RiddlebookPage(
                pack = currentPack,
                onClose = { open = false }
            )
        }
        else -> {
            InfoCard(stringResource(R.string.lbl_the_riddlebook)) {
                if (seenEdition != currentPack.editionKey) {
                    Text(
                        stringResource(R.string.fmt_new_pages, currentPack.title, currentPack.setLabel.lowercase()),
                        color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    currentPack.entries.firstOrNull()?.let {
                        Text(
                            "“${it.whisper}”",
                            color = Color.Gray, fontSize = 13.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
                RiddlebookMarginEggDescription()
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = {
                        RiddlebookProgress.markEditionSeen(context, currentPack.editionKey)
                        seenEdition = currentPack.editionKey
                        open = true
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent)
                ) {
                    Text(stringResource(R.string.open_the_riddlebook), color = Color.White)
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun RiddlebookPage(pack: RiddlePack, onClose: () -> Unit) {
    val context = LocalContext.current
    // January's Fresh Page door: opening the book is the page-turn its
    // margin sequence waits for (see JanuaryEggTriggers.kt).
    LaunchedEffect(Unit) { JanuaryFreshPage.noteBookOpened(context) }
    var foundCount by remember {
        mutableStateOf(pack.entries.count { RiddlebookProgress.isFound(context, it.id) })
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = onClose,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35))
            ) {
                Text(stringResource(R.string.close_the_book), color = Color.White)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                "📖 ${pack.title}",
                color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            tr(R.string.rim_hints_open_in_order_whisper_then, foundCount, pack.entries.size),
            color = Color.Gray, fontSize = 13.sp
        )
        Spacer(modifier = Modifier.height(12.dp))

        pack.entries.forEach { entry ->
            RiddleEntryCard(
                entry = entry,
                onFoundChanged = {
                    foundCount = pack.entries.count {
                        RiddlebookProgress.isFound(context, it.id)
                    }
                }
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun RiddleEntryCard(
    entry: RiddleEntry,
    onFoundChanged: () -> Unit
) {
    val context = LocalContext.current
    var highestOpened by remember {
        mutableStateOf(RiddlebookProgress.highestOpened(context, entry.id))
    }
    var found by remember {
        mutableStateOf(RiddlebookProgress.isFound(context, entry.id))
    }

    InfoCard(entry.eggName) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = found,
                onCheckedChange = { checked ->
                    found = checked
                    RiddlebookProgress.setFound(context, entry.id, checked)
                    onFoundChanged()
                }
            )
            Text(
                stringResource(R.string.i_found_this_one_your_word_the_book_doesn_t_peek),
                color = Color.Gray, fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.height(6.dp))

        HintTier.values().forEach { tier ->
            val opened = RiddlebookRules.isOpened(tier, highestOpened)
            val unlocked = RiddlebookRules.isUnlocked(tier, highestOpened)
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                Text(
                    tier.label.uppercase(),
                    color = if (unlocked) sovereignAccent else Color.Gray,
                    fontSize = 11.sp, fontWeight = FontWeight.Bold
                )
                when {
                    opened -> Text(
                        autoTranslated(entry.textFor(tier)),
                        color = Color.White, fontSize = 14.sp
                    )
                    unlocked -> Button(
                        onClick = {
                            highestOpened = RiddlebookRules.openTier(highestOpened, tier)
                            RiddlebookProgress.recordOpened(context, entry.id, highestOpened)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35))
                    ) {
                        Text(stringResource(R.string.fmt_open_tier, tier.label), color = Color.White, fontSize = 13.sp)
                    }
                    else -> Text(
                        RiddlebookRules.lockedReason(tier),
                        color = Color.Gray, fontSize = 12.sp
                    )
                }
            }
        }
    }
}

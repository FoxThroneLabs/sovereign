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

enum class HintTier(val label: String) {
    WHISPER("Whisper"),
    RIDDLE("Riddle"),
    NUDGE("Nudge")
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
    const val CURRENT_SET_ID: String = "set-2026-12"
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
    const val BUNDLED_JSON: String = """{"pack":{"id":"first-set","lane":"foxlink","set_id":"set-2026-12","set_label":"The five who were here first","title":"The First Set","version":1},"riddles":[{"egg":"Winking Fox","id":"winking-fox","nudge":"Friends don't knock once and wander off. Keep greeting him, warmly and more than seems polite, and watch his face while you do. One of his eyes has a secret.","riddle":"Don't go digging through the deep menus for this one. Stay with the fox himself — his own face, on his own doorstep. Strangers tap once and leave; the wink is for visitors who greet him like they mean it.","whisper":"The fox sees everyone who walks into his house. Almost nobody ever sees him back."},{"egg":"Sage's Secret","id":"sages-secret","nudge":"Ask after the fox himself, plainly, the way you'd ask a friend about her family. She knows him better than she usually lets on — and she likes being asked properly.","riddle":"Don't ask the Sage about your phone — she'll talk settings all day. Ask her about the house instead: who built it, who haunts it, whose face is on the door. Her secret isn't a fact. It's a name.","whisper":"The Sage answers a thousand questions a day, and enjoys it. There is one subject she keeps behind her teeth."},{"egg":"Court Summons","id":"court-summons","nudge":"Somewhere in this house is a document with weight to it. Documents reward the patient: open the solemn pages and read like it matters, all the way down. Summonses are served to those who linger over paper.","riddle":"A summons is a legal thing, and legal things live in paperwork. Every house keeps fine print nobody reads — the solemn pages, the terms, the record of who agreed to what. The court hides where the reading is driest.","whisper":"Some doors you knock on. This one knocks on you."},{"egg":"Lineage Erasure","id":"lineage-erasure","nudge":"Genealogies live where the house remembers itself: its history, its versions, its what's-new and what's-gone. Visit the remembering places — and don't be gentle with the record. Some lines only vanish for the persistent.","riddle":"Look backward, not forward — to old names, old versions, the record of what this house used to be. An erasure isn't a place you find. It's what happens to a line that's been struck through once too often.","whisper":"Every house keeps a family record. One page of this one keeps going missing."},{"egg":"Sleeping Fox","id":"sleeping-fox","nudge":"Settle somewhere the fox's face can see you, and simply stay. Longer than feels reasonable. Sleep is slow magic, and it never performs for a fidgeting audience.","riddle":"Put your thumbs away for this one. The fox sleeps when the house goes quiet — no tapping, no swiping, no hurrying him along. This egg belongs to the patient and the perfectly still.","whisper":"Shh. Not every secret in this house is awake."}]}"""

    fun bundled(): RiddlePack? = RiddlePackParser.parse(BUNDLED_JSON)

    // Beta hunt pages: themes and families only, never triggers or which door is real.
    const val BETA_JSON: String = """{"pack":{"id":"beta-fifteen-doors","lane":"foxlink","set_id":"set-2026-12","set_label":"Fifteen doors, one real egg","title":"The Fifteen Doors","version":99},"riddles":[{"id":"door-01","egg":"The Door of Many Greetings","whisper":"Some doors in this house notice manners.","riddle":"A single hello is weather. A run of hellos becomes a season, and one painted face may answer in kind.","nudge":"Count the impatient doors together before you trust any one of them; a crowd of knocks is not a crown."},{"id":"door-02","egg":"The Margin Door","whisper":"Books keep their smallest footprints at the edge.","riddle":"The story is not always in the printed lines. Sometimes the author walks where the page was left blank.","nudge":"Pages can be hollow too. Cross off the paper doors as a family before you call one real."},{"id":"door-03","egg":"The Midnight Door","whisper":"The house changes its mind after dark.","riddle":"Moonlight makes shadows braver and old faces less careful. One door prefers an hour most hunters sleep through.","nudge":"Night has more than one window. Finding darkness narrows the hunt; it does not finish it."},{"id":"door-04","egg":"The Door That Asks a Question","whisper":"Some locks are shaped like empty boxes.","riddle":"A house full of names may hide one name it never catalogued. Ask for what should not be on the shelf.","nudge":"Word-doors are a small family, but not every answer is the egg. Compare them before you celebrate."},{"id":"door-05","egg":"The Still Door","whisper":"Hurry is a loud kind of blindness.","riddle":"One secret waits for the hunter who stops performing. Let a room grow quiet enough to notice you.","nudge":"Patience opens a door here, yet patience alone proves nothing. Hollow things can wait too."},{"id":"door-06","egg":"The Summons Door","whisper":"Authority dislikes being ignored repeatedly.","riddle":"A court may answer persistence with ceremony. Knock like you mean to be heard, then listen for dignity.","nudge":"Ceremony is camouflage in this house. Put the solemn doors in one pile and doubt them together."},{"id":"door-07","egg":"The Locked Door","whisper":"A lock can be a portrait of a secret.","riddle":"Not every guarded thing wants a key. Some guards respond to a knock they recognize as a game.","nudge":"Guarded does not mean genuine. The vault-hearted doors can be eliminated as a group."},{"id":"door-08","egg":"The Banner Door","whisper":"Titles are not always just titles.","riddle":"The names over rooms have weight. Touch a heading often enough and the room may object.","nudge":"There are several loud headings. One reaction is a clue to a family, never proof of the real egg."},{"id":"door-09","egg":"The Erased Door","whisper":"A missing line can still cast a shadow.","riddle":"Hold on to an old face longer than politeness allows. History sometimes peeks back.","nudge":"Peek-through doors share a trick. Learn the trick once and the whole family gets easier to cross off."},{"id":"door-10","egg":"The Engine Door","whisper":"Speed has a temper.","riddle":"Rooms built for power do not enjoy being poked. A name above the machinery may snap when teased.","nudge":"Power, tools and titles make a noisy cluster. Noise is not the same as truth."},{"id":"door-11","egg":"The Spirit Door","whisper":"Connections dream when the house sleeps.","riddle":"A link between rooms may carry more than signals after midnight. Look for the shadow crossing the wire.","nudge":"Two doors borrow the moon. Do not let the first night door speak for the second."},{"id":"door-12","egg":"The Throne Door","whisper":"A crown is excellent camouflage.","riddle":"The grandest word in the house may only be grand. Test whether majesty has patience.","nudge":"If a door brags, suspect it. The real egg need not be the loudest thing here."},{"id":"door-13","egg":"The Workshop Door","whisper":"Tools remember every hand.","riddle":"A working room can hide a joke in its sign. Persistence may make the sign answer back.","nudge":"Workshop, engine and banner are cousins. Eliminate cousins together when their trick repeats."},{"id":"door-14","egg":"The Checked Door","whisper":"Proof can be a door of its own.","riddle":"A place that asks what is true may not enjoy being asked too often. Behind its arch, something watches.","nudge":"Arches are a family, not a verdict. A face behind one does not make it the face you seek."},{"id":"door-15","egg":"The Speaking Door","whisper":"One room in the house listens for exact words.","riddle":"Where commands are given, a single honest word may matter more than a speech. Speak plainly, and only what you mean.","nudge":"Word-doors must be compared: one asks a catalogue, another gives an order. The book will not choose for you."}]}"""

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
        HintTier.RIDDLE -> "Open the Whisper first."
        HintTier.NUDGE -> "Open the Riddle first."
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
        "https://raw.githubusercontent.com/biohazard12/sovereign-modules/main/repo.json"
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
                    stringResource(R.string.this_set_s_pages_are_still_being_written_the_egg) +
                        "house have changed, and the book carries no pages for " +
                        "them yet — it never prints riddles for a set that's gone. " +
                        "New pages arrive with the next pack.",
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
            stringResource(R.string.hints_open_in_order_whisper_then_riddle_then_nud) +
                "Even the Nudge won't hand you the answer; the finding is yours. " +
                "Found $foundCount of ${pack.entries.size} — the book takes your word for it.",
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
                        entry.textFor(tier),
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

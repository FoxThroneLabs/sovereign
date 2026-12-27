package com.sovereign.app

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject

/**
 * The "Top hunters" half of the egg hunt leaderboard: how many doors each
 * hunter has opened. The server side is POST /eggs/found; the podium for the
 * real egg stays with [BetaEggBoardClient.submitClaim].
 *
 * Nothing is sent until the player turns sharing on, because the Discord name
 * was promised to stay on the phone. The app does not know which door is the
 * real egg: the server refuses that one here, and the app just stops asking.
 */

data class EggHunter(val discordUsername: String, val found: Int)

/** What is already settled with the server for one hunt. */
data class EggFindLedger(
    /** Doors the server counted. */
    val counted: Set<String> = emptySet(),
    /** Doors the server will not count here; never asked about again. */
    val refused: Set<String> = emptySet(),
    /** The name the server last saw. */
    val sentName: String = ""
)

object EggFindsCore {
    enum class Reply { COUNTED, REFUSED, STOP }

    /** Doors to send now. A changed name needs one repeat so the board renames. */
    fun toSend(seen: Set<String>, ledger: EggFindLedger, name: String): List<String> {
        val fresh = (seen - ledger.counted - ledger.refused).sorted()
        if (fresh.isNotEmpty() || ledger.sentName == name) return fresh
        return ledger.counted.sorted().take(1)
    }

    /** 403 is about that one door; anything else that fails means try later. */
    fun reply(status: Int, body: String): Reply = when {
        status == 403 -> Reply.REFUSED
        status in 200..299 && foundCount(body) != null -> Reply.COUNTED
        else -> Reply.STOP
    }

    fun foundCount(body: String): Int? = try {
        val o = JSONObject(body)
        if (o.optBoolean("ok", false) && o.has("found")) o.optInt("found", 0) else null
    } catch (e: Exception) {
        null
    }

    /**
     * The server's storage can lag, so two quick finds may leave only one.
     * If it counts fewer than were sent, send them all again next time.
     */
    fun settle(ledger: EggFindLedger, serverCount: Int?): EggFindLedger =
        if (serverCount != null && serverCount < ledger.counted.size) ledger.copy(counted = emptySet())
        else ledger

    /** "progress" from /eggs/leaderboard, in the server's order. */
    fun parseHunters(root: JSONObject): List<EggHunter> {
        val arr = root.optJSONArray("progress") ?: return emptyList()
        val out = mutableListOf<EggHunter>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = BetaEggBoardRules.cleanDiscordUsername(o.optString("discordUsername", "")) ?: continue
            val found = o.optInt("found", 0)
            if (found > 0) out.add(EggHunter(name, found))
        }
        return out.take(20)
    }
}

object EggFinds {
    /** Goes up when the server counted something, so the board reloads. */
    var version by mutableIntStateOf(0)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    private fun prefs(context: Context) =
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)

    private val set get() = BetaEggBoardRules.SET_ID
    private const val SHARE_PREF = "egg_finds_share"

    fun sharing(context: Context): Boolean = prefs(context).getBoolean(SHARE_PREF, false)

    fun setSharing(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(SHARE_PREF, on).apply()
        if (on) sync(context)
    }

    private fun loadLedger(context: Context): EggFindLedger = prefs(context).let {
        EggFindLedger(
            it.getStringSet("egg_finds_counted_$set", null)?.toSet() ?: emptySet(),
            it.getStringSet("egg_finds_refused_$set", null)?.toSet() ?: emptySet(),
            it.getString("egg_finds_name_$set", "") ?: ""
        )
    }

    private fun saveLedger(context: Context, l: EggFindLedger) {
        prefs(context).edit()
            .putStringSet("egg_finds_counted_$set", l.counted)
            .putStringSet("egg_finds_refused_$set", l.refused)
            .putString("egg_finds_name_$set", l.sentName)
            .apply()
    }

    private fun allowed(context: Context): Boolean =
        isBetaHuntChannel() && sharing(context) &&
            BetaEggBoardRules.claimsEnabled(BuildConfig.CHANNEL, BuildConfig.DEBUG) &&
            !BetaEggBoardRules.countdown(System.currentTimeMillis()).closed

    /** Sends finds the server has not counted yet. Safe to call any time. */
    fun sync(context: Context) {
        val app = context.applicationContext
        scope.launch {
            if (!lock.tryLock()) return@launch
            try {
                run(app)
            } catch (e: Exception) {
                // Offline or a bad answer: the finds stay queued on the phone.
                android.util.Log.w("EggFinds", "not sent: ${e.javaClass.simpleName}")
            } finally {
                lock.unlock()
            }
        }
    }

    private suspend fun run(context: Context) {
        var last: Int? = null
        while (allowed(context)) {
            val name = savedEggUsername(context) ?: break
            val seen = BetaEggHunt.candidates.map { it.id }
                .filter { prefs(context).getBoolean(BetaEggHunt.seenPref(it), false) }.toSet()
            val ledger = loadLedger(context)
            val door = EggFindsCore.toSend(seen, ledger, name).firstOrNull() ?: break
            val (status, body) = BetaEggBoardClient.postFound(context, name, door)
            when (EggFindsCore.reply(status, body)) {
                EggFindsCore.Reply.COUNTED -> {
                    last = EggFindsCore.foundCount(body)
                    saveLedger(context, ledger.copy(counted = ledger.counted + door, sentName = name))
                }
                EggFindsCore.Reply.REFUSED ->
                    saveLedger(context, ledger.copy(refused = ledger.refused + door))
                EggFindsCore.Reply.STOP -> break
            }
            // The server keeps one record per phone; give each write time to land.
            delay(1500)
        }
        if (last != null) {
            saveLedger(context, EggFindsCore.settle(loadLedger(context), last))
            version++
        }
    }
}

/** The switch under the leaderboard name. Off until the player turns it on. */
@Composable
fun EggFindsSwitch(hasName: Boolean) {
    val context = LocalContext.current
    val theme = currentTheme()
    var on by remember { mutableStateOf(EggFinds.sharing(context)) }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                stringResource(R.string.auto_egg_share_finds),
                color = theme.bodyText, fontSize = 15.sp, fontWeight = FontWeight.Bold
            )
            Text(
                stringResource(if (hasName) R.string.auto_egg_share_finds_info else R.string.auto_egg_share_needs_name),
                color = theme.mutedText, fontSize = 13.sp, lineHeight = 18.sp
            )
        }
        Switch(
            checked = on && hasName,
            enabled = hasName,
            onCheckedChange = { on = it; EggFinds.setSharing(context, it) }
        )
    }
    if (on && hasName) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            stringResource(R.string.auto_egg_share_stop_info),
            color = theme.mutedText, fontSize = 12.sp, lineHeight = 17.sp
        )
    }
}

/** Top 20 by doors found, under the podium. */
@Composable
fun EggHuntersList(board: BetaEggLeaderboard) {
    val context = LocalContext.current
    val theme = currentTheme()
    val me = savedEggUsername(context)
    if (board.hunters.isEmpty() && !board.live) return
    Spacer(modifier = Modifier.height(16.dp))
    Text(
        "📊 " + stringResource(R.string.auto_egg_top_hunters),
        color = theme.bodyText, fontSize = 16.sp, fontWeight = FontWeight.Bold
    )
    Spacer(modifier = Modifier.height(4.dp))
    if (board.hunters.isEmpty()) {
        Text(stringResource(R.string.auto_egg_no_hunters_yet), color = theme.mutedText, fontSize = 13.sp)
        return
    }
    board.hunters.forEachIndexed { i, hunter ->
        val mine = hunter.discordUsername == me
        Row(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (mine) theme.accent.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${i + 1}. @${hunter.discordUsername}",
                color = theme.bodyText, fontSize = 15.sp,
                fontWeight = if (mine) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            Text(
                if (board.total != null) tr(R.string.auto_egg_found_of, hunter.found, board.total)
                else hunter.found.toString(),
                color = theme.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold
            )
        }
    }
}

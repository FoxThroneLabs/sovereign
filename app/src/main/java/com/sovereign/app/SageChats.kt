package com.sovereign.app

import android.content.Context
import android.util.AtomicFile
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * SageChats — Sage's saved conversations. One is open at a time; "New chat" just closes
 * it, and the new one is saved with its first message, so empty chats never pile up.
 * Kept in filesDir/sage_chats.json. The single chat older versions kept in
 * sovereign_prefs becomes the first one.
 */
data class SageChat(val id: Long, val updatedMs: Long, val turns: List<SageAI.Turn>)

/** The pure part: no Android in here. */
internal object SageChatsCore {
    const val MAX_CHATS = 30
    const val MAX_TURNS = 100

    /** [open] is the open chat's id, or 0 for a new one with nothing in it yet. */
    data class State(val open: Long = 0L, val chats: List<SageChat> = emptyList()) {
        val current: SageChat? get() = chats.firstOrNull { it.id == open }
    }

    /**
     * Adds [turns] to chat [id], or starts a chat when it is 0. Newest chat first.
     * An answer to a chat that is gone (deleted meanwhile) is dropped.
     */
    fun add(state: State, id: Long, turns: List<SageAI.Turn>, now: Long): State {
        if (turns.isEmpty()) return state
        val old = state.chats.firstOrNull { it.id == id }
        if (old == null && id != 0L) return state
        val newId = old?.id ?: maxOf(now, (state.chats.maxOfOrNull { it.id } ?: 0L) + 1)
        val chat = SageChat(newId, now, ((old?.turns ?: emptyList()) + turns).takeLast(MAX_TURNS))
        val open = if (state.open == id) newId else state.open
        return State(open, (listOf(chat) + state.chats.filter { it.id != newId }).take(MAX_CHATS))
    }

    fun delete(state: State, id: Long): State =
        State(if (state.open == id) 0L else state.open, state.chats.filter { it.id != id })

    /** What the list shows for a chat: its first question, else Sage's first words. */
    fun title(chat: SageChat): String {
        val t = (chat.turns.firstOrNull { it.role == "user" } ?: chat.turns.firstOrNull())?.text ?: ""
        val line = t.replace(Regex("\\s+"), " ").trim()
        return if (line.length <= 60) line else line.take(59).trimEnd() + "…"
    }

    fun turnsToJson(turns: List<SageAI.Turn>): JSONArray = JSONArray().apply {
        turns.forEach { t -> put(JSONObject().put("r", t.role).put("t", t.text).apply { if (t.local) put("l", true) }) }
    }

    fun turnsFromJson(arr: JSONArray?): List<SageAI.Turn> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { SageAI.Turn(it.optString("r"), it.optString("t"), it.optBoolean("l", false)) }
        }
    }

    fun toJson(state: State): String = JSONObject()
        .put("open", state.open)
        .put("chats", JSONArray().apply {
            state.chats.forEach { put(JSONObject().put("id", it.id).put("u", it.updatedMs).put("turns", turnsToJson(it.turns))) }
        }).toString()

    /** Null when the text can't be read. */
    fun fromJson(raw: String): State? = try {
        val o = JSONObject(raw)
        val arr = o.optJSONArray("chats") ?: JSONArray()
        val chats = (0 until arr.length()).mapNotNull { i ->
            val c = arr.optJSONObject(i) ?: return@mapNotNull null
            val turns = turnsFromJson(c.optJSONArray("turns"))
            if (c.optLong("id") == 0L || turns.isEmpty()) null else SageChat(c.optLong("id"), c.optLong("u"), turns)
        }
        State(o.optLong("open").takeIf { id -> chats.any { it.id == id } } ?: 0L, chats)
    } catch (e: Exception) { null }
}

object SageChats {
    private const val OLD_KEY = "sage_history_json"
    private var cache: SageChatsCore.State? = null

    private fun file(context: Context) = AtomicFile(File(context.applicationContext.filesDir, "sage_chats.json"))
    private fun prefs(context: Context) = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)

    @Synchronized
    private fun state(context: Context): SageChatsCore.State {
        cache?.let { return it }
        val saved = try { SageChatsCore.fromJson(String(file(context).readFully(), Charsets.UTF_8)) } catch (e: Exception) { null }
        var s = saved ?: SageChatsCore.State()
        // The one chat older versions kept (also what an old settings backup brings back).
        val old = prefs(context).getString(OLD_KEY, "") ?: ""
        if (old.isNotBlank()) {
            val turns = try { SageChatsCore.turnsFromJson(JSONArray(old)) } catch (e: Exception) { emptyList() }
            val moved = SageChatsCore.add(s.copy(open = 0L), 0L, turns, System.currentTimeMillis())
            if (turns.isEmpty() || write(context, moved)) {
                s = if (turns.isEmpty()) s else moved
                prefs(context).edit().remove(OLD_KEY).apply()
            }
        }
        cache = s
        return s
    }

    private fun write(context: Context, s: SageChatsCore.State): Boolean {
        val f = file(context)
        val out = try { f.startWrite() } catch (e: Exception) { return false }
        return try {
            out.write(SageChatsCore.toJson(s).toByteArray(Charsets.UTF_8))
            f.finishWrite(out)
            true
        } catch (e: Exception) {
            f.failWrite(out)
            false
        }
    }

    @Synchronized
    private fun change(context: Context, how: (SageChatsCore.State) -> SageChatsCore.State) {
        val s = how(state(context))
        cache = s
        write(context, s)
    }

    fun all(context: Context): List<SageChat> = state(context).chats
    fun openId(context: Context): Long = state(context).open
    fun openTurns(context: Context): List<SageAI.Turn> = state(context).current?.turns ?: emptyList()
    fun startNew(context: Context) = change(context) { it.copy(open = 0L) }
    fun open(context: Context, id: Long) = change(context) { s -> if (s.chats.any { it.id == id }) s.copy(open = id) else s }
    fun delete(context: Context, id: Long) = change(context) { SageChatsCore.delete(it, id) }
    fun add(context: Context, id: Long, turns: List<SageAI.Turn>) =
        change(context) { SageChatsCore.add(it, id, turns, System.currentTimeMillis()) }
}

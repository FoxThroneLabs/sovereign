package com.sovereign.app

import android.content.Context
import android.util.AtomicFile
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** One thing Sage remembers about its user: a short fact, not a chat log line. */
data class SageFact(val id: Long, val text: String, val updatedMs: Long)

/** The pure part: no Android in here. */
internal object SageMemoryCore {
    const val MAX_FACTS = 100
    const val MAX_FACT_CHARS = 300

    fun clean(text: String): String = text.replace(Regex("\\s+"), " ").trim().take(MAX_FACT_CHARS)

    private fun norm(text: String): String = clean(text).lowercase()

    /**
     * Saves [text] as a fact, newest first. A fact that is already saved (same words,
     * ignoring case and spacing) is refreshed in place instead of stacking a copy.
     */
    fun remember(facts: List<SageFact>, text: String, now: Long): List<SageFact> {
        val t = clean(text)
        if (t.isEmpty()) return facts
        val n = norm(t)
        val old = facts.firstOrNull { norm(it.text) == n }
        if (old != null) return facts.map { if (it.id == old.id) it.copy(text = t, updatedMs = now) else it }
        val id = maxOf(now, (facts.maxOfOrNull { it.id } ?: 0L) + 1)
        return (listOf(SageFact(id, t, now)) + facts).take(MAX_FACTS)
    }

    /** Replaces the words of fact [id] — a correction overwrites the old fact, never stacks on it. */
    fun replace(facts: List<SageFact>, id: Long, text: String, now: Long): List<SageFact> {
        val t = clean(text)
        if (t.isEmpty()) return facts
        return facts.map { if (it.id == id) it.copy(text = t, updatedMs = now) else it }
    }

    fun forget(facts: List<SageFact>, id: Long): List<SageFact> = facts.filter { it.id != id }

    private val FILLER = setOf("about", "that", "the", "my", "a", "an")

    private fun words(text: String): List<String> =
        norm(text).map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }

    /** The facts that have the words of [query] in them, as whole words in that order ("it" is not in "kittens"). */
    fun matching(facts: List<SageFact>, query: String): List<SageFact> {
        val q = words(query).dropWhile { it in FILLER }
        if (q.isEmpty()) return emptyList()
        val wanted = q.joinToString(" ", " ", " ")
        return facts.filter { words(it.text).joinToString(" ", " ", " ").contains(wanted) }
    }

    fun toJson(facts: List<SageFact>): String = JSONObject()
        .put("facts", JSONArray().apply {
            facts.forEach { put(JSONObject().put("id", it.id).put("t", it.text).put("u", it.updatedMs)) }
        }).toString()

    /** Null when the text can't be read. */
    fun fromJson(raw: String): List<SageFact>? = try {
        val arr = JSONObject(raw).optJSONArray("facts") ?: JSONArray()
        (0 until arr.length()).mapNotNull { i ->
            val f = arr.optJSONObject(i) ?: return@mapNotNull null
            val t = f.optString("t")
            if (f.optLong("id") == 0L || t.isBlank()) null else SageFact(f.optLong("id"), t, f.optLong("u"))
        }.take(MAX_FACTS)
    } catch (e: Exception) { null }

    /** The block folded into Sage's system prompt; empty when there is nothing saved. */
    fun promptBlock(facts: List<SageFact>): String {
        if (facts.isEmpty()) return ""
        return "\n\nWHAT YOU REMEMBER ABOUT THIS USER (facts you saved from your earlier chats with them; trust them and use them naturally — never recite the list back unless they ask what you remember):\n" +
            facts.joinToString("\n") { "- " + it.text }
    }

    enum class Command { REMEMBER, FORGET }

    /** "forget it", "forget about that, ..." — a turn of phrase, not a fact to delete. */
    private val FORGET_IT = Regex("(about\\s+)?(it|this|that|them)\\s*([^\\p{L}\\p{N}\\s].*)?", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /**
     * A typed memory command ("remember …" / "forget …"), or null when the message is
     * an ordinary chat message. "remember when …" is a question, not a command.
     */
    fun command(prompt: String): Pair<Command, String>? {
        val p = prompt.trim()
        for ((word, kind) in listOf("remember" to Command.REMEMBER, "forget" to Command.FORGET)) {
            if (p.length > word.length && p.startsWith(word, ignoreCase = true)) {
                val rest = p.substring(word.length)
                if (rest.first() != ':' && !rest.first().isWhitespace()) continue
                val text = rest.trimStart(':', ' ', '\t')
                if (text.isEmpty()) return null
                if (kind == Command.REMEMBER && text.startsWith("when ", ignoreCase = true)) return null
                if (kind == Command.FORGET && FORGET_IT.matches(text)) return null
                return kind to text
            }
        }
        return null
    }

    /** The system prompt for the memory-keeper call that runs after a chat exchange. */
    fun extractionSystem(facts: List<SageFact>): String {
        val current = if (facts.isEmpty()) "(nothing saved yet)"
            else facts.joinToString("\n") { it.id.toString() + ": " + it.text }
        return "You keep Sage's memory about its user. Sage is an assistant in the Sovereign app; its memory is a short list of saved facts.\n\n" +
            "Currently saved:\n" + current + "\n\n" +
            "Read the exchange and answer with ONLY a JSON array of operations — no other words. Operations:\n" +
            "{\"op\":\"save\",\"text\":\"a short durable fact\"}\n" +
            "{\"op\":\"replace\",\"id\":<id from the list>,\"text\":\"the corrected fact\"}\n" +
            "{\"op\":\"forget\",\"id\":<id from the list>}\n\n" +
            "Save only durable facts the USER stated: preferences, names, their projects, decisions, plans, corrections. Use replace when the user corrects a saved fact, and forget when they say a saved fact is no longer true. Never save: questions they asked, one-off requests, anything about an egg hunt, passwords, codes, or anything Sage said. Most exchanges save nothing — then answer []."
    }

    /** Applies the memory-keeper's JSON answer to [facts]; anything unreadable changes nothing. */
    fun applyOps(facts: List<SageFact>, reply: String, now: Long): List<SageFact> {
        val start = reply.indexOf('[')
        val end = reply.lastIndexOf(']')
        if (start < 0 || end <= start) return facts
        val ops = try { JSONArray(reply.substring(start, end + 1)) } catch (e: Exception) { return facts }
        var out = facts
        for (i in 0 until ops.length()) {
            val op = ops.optJSONObject(i) ?: continue
            when (op.optString("op")) {
                "save" -> out = remember(out, op.optString("text"), now)
                "replace" -> {
                    val id = op.optLong("id", 0L)
                    if (out.any { it.id == id }) out = replace(out, id, op.optString("text"), now)
                }
                "forget" -> out = forget(out, op.optLong("id", 0L))
            }
        }
        return out
    }
}

/**
 * SageMemory — what Sage remembers about its user, as curated facts.
 * Kept in filesDir/sage_memory.json. Sovereign doesn't upload or sync that file, but the
 * facts are part of what every chat sends to the AI provider the user chose ([promptBlock]),
 * and the screen says so.
 * The user can read, fix and delete every fact on the "What Sage remembers" screen.
 */
object SageMemory {
    private const val AUTO = "sage_memory_auto"
    private var cache: List<SageFact>? = null

    private fun prefs(context: Context) = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)

    /** Whether Sage picks up facts from chats by itself (a second AI call after each reply). */
    fun learns(context: Context): Boolean = prefs(context).getBoolean(AUTO, true)

    fun setLearns(context: Context, on: Boolean) = prefs(context).edit().putBoolean(AUTO, on).apply()

    private fun file(context: Context) = AtomicFile(File(context.applicationContext.filesDir, "sage_memory.json"))

    @Synchronized
    fun all(context: Context): List<SageFact> {
        cache?.let { return it }
        val saved = try { SageMemoryCore.fromJson(String(file(context).readFully(), Charsets.UTF_8)) } catch (e: Exception) { null }
        val facts = saved ?: emptyList()
        cache = facts
        return facts
    }

    private fun write(context: Context, facts: List<SageFact>): Boolean {
        val f = file(context)
        val out = try { f.startWrite() } catch (e: Exception) { return false }
        return try {
            out.write(SageMemoryCore.toJson(facts).toByteArray(Charsets.UTF_8))
            f.finishWrite(out)
            true
        } catch (e: Exception) {
            f.failWrite(out)
            false
        }
    }

    @Synchronized
    private fun change(context: Context, how: (List<SageFact>) -> List<SageFact>) {
        val facts = how(all(context))
        cache = facts
        write(context, facts)
    }

    fun remember(context: Context, text: String) =
        change(context) { SageMemoryCore.remember(it, text, System.currentTimeMillis()) }

    fun replace(context: Context, id: Long, text: String) =
        change(context) { SageMemoryCore.replace(it, id, text, System.currentTimeMillis()) }

    fun forget(context: Context, id: Long) = change(context) { SageMemoryCore.forget(it, id) }

    /** Drops the fact mentioning [query], if exactly one does. Returns all that mention it. */
    fun forgetMatching(context: Context, query: String): List<SageFact> {
        var found = emptyList<SageFact>()
        change(context) { facts ->
            found = SageMemoryCore.matching(facts, query)
            if (found.size == 1) SageMemoryCore.forget(facts, found[0].id) else facts
        }
        return found
    }

    fun clear(context: Context) = change(context) { emptyList() }

    /**
     * Applies memory-keeper operations. [asked] is the list the keeper was shown: if the user
     * changed or cleared it since, or turned learning off, the answer is dropped.
     */
    fun applyOps(context: Context, asked: List<SageFact>, reply: String) = change(context) { facts ->
        if (facts == asked && learns(context)) SageMemoryCore.applyOps(facts, reply, System.currentTimeMillis()) else facts
    }

    fun promptBlock(context: Context): String = SageMemoryCore.promptBlock(all(context))
}

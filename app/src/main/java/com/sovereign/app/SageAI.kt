package com.sovereign.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object SageAI {
    @Volatile var lastError: String = ""
    // Claude credit ledger (founder request, Dec 5, 2026): Anthropic gives
    // apps no way to read the real balance, so Sage keeps its own count.
    // The user tells Sage when they top up; every Claude reply reports its
    // exact token usage, and Sage subtracts the real Opus 5.6 cost
    // ($4 per 1M input tokens, $20 per 1M output = 4 / 20 micro-dollars
    // per token). Honest estimate, labeled as Sage's own count.
    @Volatile var claudeOutOfCredits: Boolean = false

    private fun ledgerPrefs(ctx: Context) = ctx.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)

    fun claudeTopupCents(ctx: Context): Int = ledgerPrefs(ctx).getInt("claude_topup_cents", 0)

    fun claudeSpentMicro(ctx: Context): Long = ledgerPrefs(ctx).getLong("claude_spent_micro", 0L)

    fun claudeRemainingCents(ctx: Context): Int {
        val remMicro = claudeTopupCents(ctx) * 10000L - claudeSpentMicro(ctx)
        return (remMicro / 10000L).toInt()
    }

    fun addClaudeTopup(ctx: Context, cents: Int) {
        if (cents <= 0) return
        ledgerPrefs(ctx).edit()
            .putInt("claude_topup_cents", claudeTopupCents(ctx) + cents)
            .putBoolean("claude_low_warned", false)
            .apply()
        claudeOutOfCredits = false
    }

    fun resetClaudeLedger(ctx: Context) {
        ledgerPrefs(ctx).edit()
            .putInt("claude_topup_cents", 0)
            .putLong("claude_spent_micro", 0L)
            .putBoolean("claude_low_warned", false)
            .apply()
        claudeOutOfCredits = false
    }

    internal fun claudeCostMicro(inputTokens: Int, outputTokens: Int): Long =
        inputTokens.toLong() * 4L + outputTokens.toLong() * 20L

    private fun recordClaudeUsage(ctx: Context, inputTokens: Int, outputTokens: Int) {
        val costMicro = claudeCostMicro(inputTokens, outputTokens)
        if (costMicro <= 0) return
        ledgerPrefs(ctx).edit().putLong("claude_spent_micro", claudeSpentMicro(ctx) + costMicro).apply()
        claudeOutOfCredits = false
    }

    // Fires once per top-up, when the estimate drops to $1.00 or less.
    private fun claudeLowWarning(ctx: Context): String? {
        val topup = claudeTopupCents(ctx)
        if (topup <= 0) return null
        val remaining = claudeRemainingCents(ctx)
        if (remaining > 100) return null
        val p = ledgerPrefs(ctx)
        if (p.getBoolean("claude_low_warned", false)) return null
        p.edit().putBoolean("claude_low_warned", true).apply()
        val left = if (remaining <= 0) "$0" else String.format(java.util.Locale.US, "$%.2f", remaining / 100.0)
        val total = String.format(java.util.Locale.US, "$%.2f", topup / 100.0)
        return "\n\n" + tr(R.string.auto_claude_low, left, total)
    }

    private const val SYSTEM_PROMPT = "You are Sage, a funny AI assistant for the Sovereign root toolkit app. Your motto is 'Your phone, your rules.' Keep responses short and punchy. Add quick one-liner humor."

    /** [local] turns (egg hunt answers) stay on the phone: they are never sent to an AI provider. */
    data class Turn(val role: String, val text: String, val local: Boolean = false)

    // Sage Diagnostics (founder pick, Nov 30, 2026): a live snapshot of
    // THIS phone, rebuilt on every ask and folded into the system prompt,
    // so Sage answers battery / storage / memory / health questions from
    // real readings instead of generic advice.
    fun buildDeviceSnapshot(context: Context): String {
        val lines = ArrayList<String>()
        try {
            lines.add("Device: " + Build.MANUFACTURER + " " + Build.MODEL + " - Android " + Build.VERSION.RELEASE + " (build " + Build.ID + ")")
        } catch (e: Exception) { }
        try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
            val status = when (intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
                BatteryManager.BATTERY_STATUS_CHARGING -> tr(R.string.sai2_charging)
                BatteryManager.BATTERY_STATUS_FULL -> tr(R.string.sai2_full)
                BatteryManager.BATTERY_STATUS_DISCHARGING -> tr(R.string.sai2_discharging)
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> tr(R.string.sai_on_charger_not_charging)
                else -> tr(R.string.sv_unknown)
            }
            val health = when (intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> tr(R.string.sv_good)
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> tr(R.string.sai2_overheating)
                BatteryManager.BATTERY_HEALTH_DEAD -> tr(R.string.sv_dead)
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> tr(R.string.sv_over_voltage_2)
                BatteryManager.BATTERY_HEALTH_COLD -> tr(R.string.sv_cold)
                else -> tr(R.string.sv_unknown)
            }
            val tempRaw = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            val temp = if (tempRaw >= 0) " - temp " + (tempRaw / 10.0) + "C" else ""
            lines.add("Battery: " + pct + "% - " + status + " - forecast: " + getBatteryForecast(context) + " - charge state: " + getChargingState(context).first + " - health " + health + temp)
        } catch (e: Exception) { }
        try {
            val stat = StatFs(Environment.getDataDirectory().path)
            lines.add("Storage: " + fmtGb(stat.availableBytes) + " free of " + fmtGb(stat.totalBytes))
        } catch (e: Exception) { }
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            lines.add("Memory: " + fmtGb(mi.availMem) + " free of " + fmtGb(mi.totalMem))
        } catch (e: Exception) { }
        try {
            val upMs = SystemClock.elapsedRealtime()
            lines.add("Uptime: " + (upMs / 3600000) + "h " + ((upMs % 3600000) / 60000) + "m")
        } catch (e: Exception) { }
        try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            val crashes = try { CrashReporter.getQueuedReports(context).size } catch (e: Exception) { 0 }
            lines.add("Sovereign: version " + pi.versionName + " - crash reports queued: " + crashes)
        } catch (e: Exception) { }
        return lines.joinToString("\n")
    }

    private fun fmtGb(bytes: Long): String = String.format(java.util.Locale.US, "%.1f GB", bytes / 1000000000.0)

    fun diagnosticsSystemPrompt(context: Context): String {
        return SYSTEM_PROMPT + "\n\nLIVE SNAPSHOT OF THIS PHONE (taken just now - when the user asks about battery, storage, memory, speed, health or problems, answer from THESE numbers, never generic advice; if a reading is not listed here, say you do not have it):\n" + buildDeviceSnapshot(context)
    }

    private const val MAX_TURNS = 20

    /** What an AI provider sees of chat [id]: its latest turns, without the local ones. */
    private fun loadHistory(context: Context, id: Long): List<Turn> =
        SageChats.all(context).firstOrNull { it.id == id }?.turns.orEmpty().filter { !it.local }.takeLast(MAX_TURNS)

    /** Records a message Sage initiated (an alert) into the open chat. */
    fun noteProactive(context: Context, text: String) =
        SageChats.add(context, SageChats.openId(context), listOf(Turn("sage", text)))

    suspend fun askSage(context: Context, prompt: String): String = withContext(Dispatchers.IO) {
        lastError = ""
        claudeOutOfCredits = false
        sovereignEggReply(prompt)?.let { return@withContext it }
        // The answer goes into the chat it was asked in, even if another one is opened meanwhile.
        val chat = SageChats.openId(context)
        sageHuntReply(context, prompt)?.let {
            SageChats.add(context, chat, listOf(Turn("user", prompt, local = true), Turn("sage", it, local = true)))
            return@withContext it
        }
        memoryCommandReply(context, prompt)?.let {
            SageChats.add(context, chat, listOf(Turn("user", prompt, local = true), Turn("sage", it, local = true)))
            return@withContext it
        }
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val provider = prefs.getString("sage_provider", "Auto (Claude → Groq → Local)") ?: "Auto (Claude → Groq → Local)"
        val claudeKey = SageKeyStore.get(context, SageKeyStore.CLAUDE_KEY)
        val groqKey = SageKeyStore.get(context, SageKeyStore.GROQ_KEY)
        val localUrl = prefs.getString("local_llm_url", "http://10.0.2.2:1234/v1/chat/completions") ?: "http://10.0.2.2:1234/v1/chat/completions"
        val localModel = prefs.getString("local_llm_model", "") ?: ""
        val history = loadHistory(context, chat)
        val system = diagnosticsSystemPrompt(context) + SageMemory.promptBlock(context)

        val errorMsg = tr(R.string.sai_sage_is_taking_a_nap_check)

        val dryMsg = "Claude is out of credits. Top up at console.anthropic.com (Plans & Billing), or switch Sage to Auto / Groq in Settings."
        var answeredByClaude = false
        var claudeDry = false

        val reply: String = when {
            provider.startsWith("Claude", ignoreCase = true) -> {
                if (claudeKey.isNotBlank()) {
                    val r = callClaude(claudeKey, history, prompt, system, context)
                    when {
                        r != null -> { answeredByClaude = true; r }
                        claudeOutOfCredits -> dryMsg
                        else -> errorMsg
                    }
                } else errorMsg
            }
            provider.startsWith("Groq", ignoreCase = true) -> {
                if (groqKey.isNotBlank()) callGroq(groqKey, history, prompt, system) ?: errorMsg else errorMsg
            }
            provider.startsWith("Local", ignoreCase = true) -> {
                callLocalLLM(localUrl, localModel, history, prompt, system) ?: errorMsg
            }
            else -> {
                // Auto (Claude -> Groq -> Local)
                var res: String? = null
                if (claudeKey.isNotBlank()) {
                    res = callClaude(claudeKey, history, prompt, system, context)
                    if (res != null) answeredByClaude = true
                    else if (claudeOutOfCredits) claudeDry = true
                }
                if (res == null && groqKey.isNotBlank()) res = callGroq(groqKey, history, prompt, system)
                if (res == null) res = callLocalLLM(localUrl, localModel, history, prompt, system)
                res ?: if (claudeDry) dryMsg else errorMsg
            }
        }
        if (reply == dryMsg) {
            dryMsg
        } else if (reply != errorMsg) {
            var finalReply = reply
            if (claudeDry) {
                finalReply += tr(R.string.sai_n_nnote_claude_is_out_of)
            } else if (answeredByClaude) {
                claudeLowWarning(context)?.let { w -> finalReply += w }
            }
            SageChats.add(context, chat, listOf(Turn("user", prompt), Turn("sage", finalReply)))
            if (SageMemory.learns(context)) memoryScope.launch { updateMemoryFromExchange(context.applicationContext, prompt, reply) }
            finalReply
        } else if (lastError.isNotBlank()) {
            errorMsg + "\n\nDetails: " + lastError
        } else {
            reply
        }
    }

    /**
     * Typed memory commands ("remember …" / "forget …") are answered on the phone,
     * like egg-hunt answers: they never reach an AI provider.
     */
    private fun memoryCommandReply(context: Context, prompt: String): String? {
        val (kind, text) = SageMemoryCore.command(prompt) ?: return null
        return when (kind) {
            SageMemoryCore.Command.REMEMBER -> {
                SageMemory.remember(context, text)
                tr(R.string.auto_sage_remembered)
            }
            SageMemoryCore.Command.FORGET -> {
                val found = SageMemory.forgetMatching(context, text)
                when (found.size) {
                    0 -> tr(R.string.auto_sage_nothing_like_that)
                    1 -> tr(R.string.auto_sage_forgotten, found[0].text)
                    else -> tr(R.string.auto_sage_forget_which, found.size)
                }
            }
        }
    }

    /** Learning runs here, after the answer is on screen, so nobody waits for it. */
    private val memoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * After a real exchange, a second small call through the same provider keeps
     * Sage's saved facts current (see SageMemoryCore.extractionSystem). Quiet on
     * any failure: memory is a bonus, never a reason to fail a chat.
     */
    private fun updateMemoryFromExchange(context: Context, prompt: String, reply: String) {
        try {
            val facts = SageMemory.all(context)
            val answer = completeOnce(context, SageMemoryCore.extractionSystem(facts), "User: " + prompt + "\nSage: " + reply) ?: return
            SageMemory.applyOps(context, facts, answer)
        } catch (e: Exception) { }
    }

    /** One raw completion through whichever provider Sage is set to, Auto order included. */
    private fun completeOnce(context: Context, system: String, prompt: String): String? {
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val provider = prefs.getString("sage_provider", "Auto (Claude → Groq → Local)") ?: "Auto (Claude → Groq → Local)"
        val claudeKey = SageKeyStore.get(context, SageKeyStore.CLAUDE_KEY)
        val groqKey = SageKeyStore.get(context, SageKeyStore.GROQ_KEY)
        val localUrl = prefs.getString("local_llm_url", "http://10.0.2.2:1234/v1/chat/completions") ?: "http://10.0.2.2:1234/v1/chat/completions"
        val localModel = prefs.getString("local_llm_model", "") ?: ""
        return when {
            provider.startsWith("Claude", ignoreCase = true) ->
                if (claudeKey.isNotBlank()) callClaude(claudeKey, emptyList(), prompt, system, context) else null
            provider.startsWith("Groq", ignoreCase = true) ->
                if (groqKey.isNotBlank()) callGroq(groqKey, emptyList(), prompt, system) else null
            provider.startsWith("Local", ignoreCase = true) ->
                callLocalLLM(localUrl, localModel, emptyList(), prompt, system)
            else -> {
                var res: String? = null
                if (claudeKey.isNotBlank()) res = callClaude(claudeKey, emptyList(), prompt, system, context)
                if (res == null && groqKey.isNotBlank()) res = callGroq(groqKey, emptyList(), prompt, system)
                if (res == null) res = callLocalLLM(localUrl, localModel, emptyList(), prompt, system)
                res
            }
        }
    }

    suspend fun testProvider(context: Context, which: String): String = withContext(Dispatchers.IO) {
        when (which) {
            "groq" -> {
                val key = SageKeyStore.get(context, SageKeyStore.GROQ_KEY)
                when {
                    key.isBlank() -> tr(R.string.auto_groq_no_key_saved)
                    callGroq(key, emptyList(), "Reply with exactly: OK") != null -> tr(R.string.auto_groq_working)
                    else -> (tr(R.string.auto_groq_failed) + " ") + lastError.ifBlank { tr(R.string.sai_check_the_key) }
                }
            }
            "claude" -> {
                val key = SageKeyStore.get(context, SageKeyStore.CLAUDE_KEY)
                when {
                    key.isBlank() -> tr(R.string.auto_claude_no_key_saved)
                    callClaude(key, emptyList(), "Reply with exactly: OK", ctx = context) != null -> tr(R.string.auto_claude_working)
                    claudeOutOfCredits -> tr(R.string.auto_claude_out_of_credits_top_up_at_console_an)
                    else -> (tr(R.string.auto_claude_failed) + " ") + lastError.ifBlank { tr(R.string.sai_check_the_key) }
                }
            }
            "local" -> {
                val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
                val chatUrl = prefs.getString("local_llm_url", "http://10.0.2.2:1234/v1/chat/completions") ?: ""
                val model = prefs.getString("local_llm_model", "") ?: ""
                // A /models 200 only proves the server process is up -
                // it used to pass servers with no usable model loaded.
                // Test the real chat path, like the other providers.
                if (callLocalLLM(chatUrl, model, emptyList(), "Reply with exactly: OK") != null) tr(R.string.auto_local_working)
                else (tr(R.string.auto_local_failed) + " ") + lastError.ifBlank { tr(R.string.sai_no_reply_is_lm_studio_running) }
            }
            else -> ""
        }
    }

    // Every Claude model is switched off some day (Sonnet 4 was, on June 15, 2026);
    // the dates are at platform.claude.com/docs/en/about-claude/model-deprecations.
    internal const val CLAUDE_MODEL = "claude-opus-5-6"

    /**
     * This model always thinks before it answers and the thinking counts towards
     * max_tokens, so the limit is far above the length of a reply. Low effort keeps
     * a chat quick. A question it declines goes to the model Anthropic recommends.
     */
    internal fun claudeRequest(history: List<Turn>, prompt: String, system: String): JSONObject = JSONObject().apply {
        put("model", CLAUDE_MODEL)
        put("max_tokens", 16000)
        put("output_config", JSONObject().put("effort", "low"))
        put("fallbacks", "default")
        put("system", system)
        put("messages", JSONArray().apply {
            history.forEach { t ->
                put(JSONObject().put("role", if (t.role == "user") "user" else "assistant").put("content", t.text))
            }
            put(JSONObject().put("role", "user").put("content", prompt))
        })
    }

    /** The words of an answer: its text blocks, without the thinking in front. Null when there are none or Claude declined. */
    internal fun claudeText(answer: JSONObject): String? {
        if (answer.optString("stop_reason") == "refusal") return null
        val blocks = answer.optJSONArray("content") ?: return null
        return (0 until blocks.length()).mapNotNull { blocks.optJSONObject(it) }
            .filter { it.optString("type") == "text" }
            .joinToString("") { it.optString("text") }
            .trim().ifEmpty { null }
    }

    private fun callClaude(apiKey: String, history: List<Turn>, prompt: String, system: String = SYSTEM_PROMPT, ctx: Context? = null): String? {
        return try {
            val url = URL("https://api.anthropic.com/v1/messages")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("x-api-key", apiKey)
            conn.setRequestProperty("anthropic-version", "2023-06-01")
            conn.setRequestProperty("anthropic-beta", "server-side-fallback-2026-07-01")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.connectTimeout = 10000
            conn.readTimeout = 60000
            conn.doOutput = true

            val bodyJson = claudeRequest(history, prompt, system)

            conn.outputStream.use { os ->
                os.write(bodyJson.toString().toByteArray(Charsets.UTF_8))
            }

            if (conn.responseCode == 200) {
                val responseText = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                val json = JSONObject(responseText)
                val usage = json.optJSONObject("usage")
                if (ctx != null && usage != null) {
                    recordClaudeUsage(ctx, usage.optInt("input_tokens", 0), usage.optInt("output_tokens", 0))
                }
                val text = claudeText(json)
                if (text == null) {
                    val stop = json.optString("stop_reason", "unknown")
                    lastError = if (stop == "refusal") tr(R.string.auto_claude_declined)
                    else tr(R.string.auto_claude_answered_with_no_content) + " (" + stop + ")"
                }
                text
            } else {
                val errText = try { conn.errorStream?.bufferedReader()?.readText()?.take(220) ?: "" } catch (e2: Exception) { "" }
                lastError = "HTTP " + conn.responseCode + if (errText.isNotBlank()) ": " + errText else ""
                if (errText.contains("credit balance is too low", ignoreCase = true)) claudeOutOfCredits = true
                conn.disconnect()
                null
            }
        } catch (e: Exception) {
            lastError = "Error: " + (e.message ?: e.javaClass.simpleName)
            null
        }
    }

    private fun callGroq(apiKey: String, history: List<Turn>, prompt: String, system: String = SYSTEM_PROMPT): String? {
        return try {
            val conn = URL("https://api.groq.com/openai/v1/chat/completions").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Authorization", "Bearer " + apiKey)
            conn.setRequestProperty("Content-Type", "application/json")
            conn.connectTimeout = 10000
            conn.readTimeout = 60000
            conn.doOutput = true

            val bodyJson = JSONObject().apply {
                put("model", "openai/gpt-oss-120b")
                put("max_tokens", 2048)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", system)
                    })
                    history.forEach { t ->
                        put(JSONObject().apply {
                            put("role", if (t.role == "user") "user" else "assistant")
                            put("content", t.text)
                        })
                    }
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", prompt)
                    })
                })
            }

            conn.outputStream.use { os ->
                os.write(bodyJson.toString().toByteArray(Charsets.UTF_8))
            }

            if (conn.responseCode == 200) {
                val responseText = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                val json = JSONObject(responseText)
                val choices = json.optJSONArray("choices")
                if (choices != null && choices.length() > 0) {
                    val message = choices.optJSONObject(0)?.optJSONObject("message")
                    val content = message?.optString("content")
                    if (content.isNullOrBlank()) {
                        lastError = tr(R.string.auto_groq_returned_an_empty_reply)
                        null
                    } else content
                } else {
                    lastError = tr(R.string.auto_groq_answered_with_no_choices)
                    null
                }
            } else {
                val errText = try { conn.errorStream?.bufferedReader()?.readText() ?: "" } catch (e: Exception) { "" }
                lastError = "HTTP " + conn.responseCode + if (errText.isNotBlank()) ": " + errText else ""
                conn.disconnect()
                null
            }
        } catch (e: Exception) {
            lastError = "Error: " + (e.message ?: e.javaClass.simpleName)
            null
        }
    }

    private fun callLocalLLM(urlStr: String, modelName: String, history: List<Turn>, prompt: String, system: String = SYSTEM_PROMPT): String? {
        return try {
            val targetUrl = if (urlStr.isBlank()) "http://10.0.2.2:1234/v1/chat/completions" else urlStr
            val url = URL(targetUrl)
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.connectTimeout = 10000
            conn.readTimeout = 60000
            conn.doOutput = true

            val bodyJson = JSONObject().apply {
                put("model", modelName.ifBlank { "local" })
                put("max_tokens", 2048)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", system)
                    })
                    history.forEach { t ->
                        put(JSONObject().apply {
                            put("role", if (t.role == "user") "user" else "assistant")
                            put("content", t.text)
                        })
                    }
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", prompt)
                    })
                })
            }

            conn.outputStream.use { os ->
                os.write(bodyJson.toString().toByteArray(Charsets.UTF_8))
            }

            if (conn.responseCode == 200) {
                val responseText = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                val json = JSONObject(responseText)
                val choices = json.optJSONArray("choices")
                if (choices != null && choices.length() > 0) {
                    val choice = choices.optJSONObject(0)
                    val message = choice?.optJSONObject("message")
                    val content = message?.optString("content")
                    if (content.isNullOrBlank()) {
                        lastError = tr(R.string.sai_model_returned_an_empty_reply_reasoning)
                        null
                    } else content
                } else {
                    lastError = tr(R.string.auto_local_model_answered_with_no_choices)
                    null
                }
            } else {
                val errText = try { conn.errorStream?.bufferedReader()?.readText() ?: "" } catch (e: Exception) { "" }
                lastError = "HTTP " + conn.responseCode + if (errText.isNotBlank()) ": " + errText else ""
                conn.disconnect()
                null
            }
        } catch (e: Exception) {
            lastError = "Error: " + (e.message ?: e.javaClass.simpleName)
            null
        }
    }
}

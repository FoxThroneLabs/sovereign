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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object SageAI {
    @Volatile var lastError: String = ""
    private const val SYSTEM_PROMPT = "You are Sage, a funny AI assistant for the Sovereign root toolkit app. Your motto is 'Your phone, your rules.' Keep responses short and punchy. Add quick one-liner humor."

    data class Turn(val role: String, val text: String)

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
                BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
                BatteryManager.BATTERY_STATUS_FULL -> "Full"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "On charger, not charging"
                else -> "Unknown"
            }
            val health = when (intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheating"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
                BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
                else -> "Unknown"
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

    private const val HISTORY_KEY = "sage_history_json"
    private const val MAX_TURNS = 20

    fun loadHistory(context: Context): List<Turn> {
        val raw = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE).getString(HISTORY_KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<Turn>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(Turn(o.optString("r"), o.optString("t")))
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun clearHistory(context: Context) {
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE).edit().remove(HISTORY_KEY).apply()
    }

    private fun recordTurns(context: Context, userText: String, sageText: String) {
        val turns = loadHistory(context).toMutableList()
        turns.add(Turn("user", userText))
        turns.add(Turn("sage", sageText))
        val arr = JSONArray()
        turns.takeLast(MAX_TURNS).forEach { t ->
            arr.put(JSONObject().apply { put("r", t.role); put("t", t.text) })
        }
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE).edit().putString(HISTORY_KEY, arr.toString()).apply()
    }

    /** Records a message Sage initiated (an alert) into the chat history. */
    fun noteProactive(context: Context, text: String) {
        val turns = loadHistory(context).toMutableList()
        turns.add(Turn("sage", text))
        val arr = JSONArray()
        turns.takeLast(MAX_TURNS).forEach { t ->
            arr.put(JSONObject().apply { put("r", t.role); put("t", t.text) })
        }
        context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE).edit().putString(HISTORY_KEY, arr.toString()).apply()
    }

    suspend fun askSage(context: Context, prompt: String): String = withContext(Dispatchers.IO) {
        lastError = ""
        sovereignEggReply(prompt)?.let { return@withContext it }
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val provider = prefs.getString("sage_provider", "Auto (Claude → Groq → Gemini → Local)") ?: "Auto (Claude → Groq → Gemini → Local)"
        val claudeKey = SageKeyStore.get(context, SageKeyStore.CLAUDE_KEY)
        val geminiKey = SageKeyStore.get(context, SageKeyStore.GEMINI_KEY)
        val groqKey = SageKeyStore.get(context, SageKeyStore.GROQ_KEY)
        val localUrl = prefs.getString("local_llm_url", "http://10.0.2.2:1234/v1/chat/completions") ?: "http://10.0.2.2:1234/v1/chat/completions"
        val localModel = prefs.getString("local_llm_model", "") ?: ""
        val history = loadHistory(context)
        val system = diagnosticsSystemPrompt(context)

        val errorMsg = "Sage is taking a nap! Check your API keys in Settings. 😴"

        val reply: String = when {
            provider.startsWith("Claude", ignoreCase = true) -> {
                if (claudeKey.isNotBlank()) callClaude(claudeKey, history, prompt, system) ?: errorMsg else errorMsg
            }
            provider.startsWith("Gemini", ignoreCase = true) -> {
                if (geminiKey.isNotBlank()) callGemini(geminiKey, history, prompt, system) ?: errorMsg else errorMsg
            }
            provider.startsWith("Groq", ignoreCase = true) -> {
                if (groqKey.isNotBlank()) callGroq(groqKey, history, prompt, system) ?: errorMsg else errorMsg
            }
            provider.startsWith("Local", ignoreCase = true) -> {
                callLocalLLM(localUrl, localModel, history, prompt, system) ?: errorMsg
            }
            else -> {
                // Auto (Claude -> Groq -> Gemini -> Local)
                var res: String? = null
                if (claudeKey.isNotBlank()) res = callClaude(claudeKey, history, prompt, system)
                if (res == null && groqKey.isNotBlank()) res = callGroq(groqKey, history, prompt, system)
                if (res == null && geminiKey.isNotBlank()) res = callGemini(geminiKey, history, prompt, system)
                if (res == null) res = callLocalLLM(localUrl, localModel, history, prompt, system)
                res ?: errorMsg
            }
        }
        if (reply != errorMsg) {
            recordTurns(context, prompt, reply)
            reply
        } else if (lastError.isNotBlank()) {
            errorMsg + "\n\nDetails: " + lastError
        } else {
            reply
        }
    }

    suspend fun testProvider(context: Context, which: String): String = withContext(Dispatchers.IO) {
        when (which) {
            "gemini" -> {
                val key = SageKeyStore.get(context, SageKeyStore.GEMINI_KEY)
                when {
                    key.isBlank() -> "Gemini: no key saved"
                    callGemini(key, emptyList(), "Reply with exactly: OK") != null -> "Gemini: WORKING"
                    else -> "Gemini: FAILED - " + lastError.ifBlank { "check the key" }
                }
            }
            "groq" -> {
                val key = SageKeyStore.get(context, SageKeyStore.GROQ_KEY)
                when {
                    key.isBlank() -> "Groq: no key saved"
                    callGroq(key, emptyList(), "Reply with exactly: OK") != null -> "Groq: WORKING"
                    else -> "Groq: FAILED - " + lastError.ifBlank { "check the key" }
                }
            }
            "claude" -> {
                val key = SageKeyStore.get(context, SageKeyStore.CLAUDE_KEY)
                when {
                    key.isBlank() -> "Claude: no key saved"
                    callClaude(key, emptyList(), "Reply with exactly: OK") != null -> "Claude: WORKING"
                    else -> "Claude: FAILED - " + lastError.ifBlank { "check the key" }
                }
            }
            "local" -> {
                val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
                val chatUrl = prefs.getString("local_llm_url", "http://10.0.2.2:1234/v1/chat/completions") ?: ""
                val model = prefs.getString("local_llm_model", "") ?: ""
                // A /models 200 only proves the server process is up -
                // it used to pass servers with no usable model loaded.
                // Test the real chat path, like the other providers.
                if (callLocalLLM(chatUrl, model, emptyList(), "Reply with exactly: OK") != null) "Local: WORKING"
                else "Local: FAILED - " + lastError.ifBlank { "no reply (is LM Studio running, with a model loaded?)" }
            }
            else -> ""
        }
    }

    private fun callClaude(apiKey: String, history: List<Turn>, prompt: String, system: String = SYSTEM_PROMPT): String? {
        return try {
            val url = URL("https://api.anthropic.com/v1/messages")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("x-api-key", apiKey)
            conn.setRequestProperty("anthropic-version", "2023-06-01")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.doOutput = true

            val bodyJson = JSONObject().apply {
                put("model", "claude-sonnet-4-20250514")
                put("max_tokens", 500)
                put("system", system)
                put("messages", JSONArray().apply {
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
                val contentArray = json.optJSONArray("content")
                if (contentArray != null && contentArray.length() > 0) {
                    val text = contentArray.optJSONObject(0)?.optString("text")
                    if (text.isNullOrBlank()) {
                        lastError = "Claude answered with no text (stop reason: " + json.optString("stop_reason", "unknown") + ")"
                        null
                    } else text
                } else {
                    lastError = "Claude answered with no content"
                    null
                }
            } else {
                val errText = try { conn.errorStream?.bufferedReader()?.readText()?.take(220) ?: "" } catch (e2: Exception) { "" }
                lastError = "HTTP " + conn.responseCode + if (errText.isNotBlank()) ": " + errText else ""
                conn.disconnect()
                null
            }
        } catch (e: Exception) {
            lastError = "Error: " + (e.message ?: e.javaClass.simpleName)
            null
        }
    }

    private fun callGemini(apiKey: String, history: List<Turn>, prompt: String, system: String = SYSTEM_PROMPT): String? {
        var result = callGeminiOnce(apiKey, history, prompt, system)
        var attempt = 0
        while (result == null && attempt < 2 && (lastError.startsWith("HTTP 503") || lastError.startsWith("HTTP 429"))) {
            attempt++
            try { Thread.sleep(if (attempt == 1) 2000L else 5000L) } catch (e: InterruptedException) { break }
            result = callGeminiOnce(apiKey, history, prompt, system)
        }
        return result
    }

    private fun callGeminiOnce(apiKey: String, history: List<Turn>, prompt: String, system: String = SYSTEM_PROMPT): String? {
        return try {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("x-goog-api-key", apiKey)
            conn.setRequestProperty("Content-Type", "application/json")
            conn.connectTimeout = 10000
            conn.readTimeout = 30000
            conn.doOutput = true

            val bodyJson = JSONObject().apply {
                put("system_instruction", JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", system) })
                    })
                })
                put("contents", JSONArray().apply {
                    history.forEach { t ->
                        put(JSONObject().apply {
                            put("role", if (t.role == "user") "user" else "model")
                            put("parts", JSONArray().apply {
                                put(JSONObject().apply { put("text", t.text) })
                            })
                        })
                    }
                    put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply { put("text", prompt) })
                        })
                    })
                })
                put("generationConfig", JSONObject().apply {
                    put("maxOutputTokens", 500)
                })
            }

            conn.outputStream.use { os ->
                os.write(bodyJson.toString().toByteArray(Charsets.UTF_8))
            }

            if (conn.responseCode == 200) {
                val responseText = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                val json = JSONObject(responseText)
                val candidates = json.optJSONArray("candidates")
                val first = candidates?.optJSONObject(0)
                val content = first?.optJSONObject("content")
                val parts = content?.optJSONArray("parts")
                val text = parts?.optJSONObject(0)?.optString("text")
                if (text.isNullOrBlank()) {
                    val reason = first?.optString("finishReason")?.takeIf { it.isNotBlank() }
                        ?: json.optJSONObject("promptFeedback")?.optString("blockReason")?.takeIf { it.isNotBlank() }
                    lastError = "Gemini answered with no text" + if (reason != null) " (reason: $reason)" else " - the model returned an empty answer"
                    null
                } else text
            } else {
                val errText = try { conn.errorStream?.bufferedReader()?.readText()?.take(220) ?: "" } catch (e2: Exception) { "" }
                lastError = "HTTP " + conn.responseCode + if (errText.isNotBlank()) ": " + errText else ""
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
                        lastError = "Groq returned an empty reply"
                        null
                    } else content
                } else {
                    lastError = "Groq answered with no choices"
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
                        lastError = "Model returned an empty reply (reasoning models can burn the token limit thinking - limit raised, try again)"
                        null
                    } else content
                } else {
                    lastError = "Local model answered with no choices"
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

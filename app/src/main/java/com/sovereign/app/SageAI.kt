package com.sovereign.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object SageAI {
    @Volatile var lastError: String = ""
    private const val SYSTEM_PROMPT = "You are Sage, a funny AI assistant for the Sovereign root toolkit app. Your motto is 'Your phone, your rules.' Keep responses short and punchy. Add quick one-liner humor."

    suspend fun askSage(context: Context, prompt: String): String = withContext(Dispatchers.IO) {
        sovereignEggReply(prompt)?.let { return@withContext it }
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val provider = prefs.getString("sage_provider", "Auto (Claude → Gemini → Local)") ?: "Auto (Claude → Gemini → Local)"
        val claudeKey = SageKeyStore.get(context, SageKeyStore.CLAUDE_KEY)
        val geminiKey = SageKeyStore.get(context, SageKeyStore.GEMINI_KEY)
        val localUrl = prefs.getString("local_llm_url", "http://10.0.2.2:1234/v1/chat/completions") ?: "http://10.0.2.2:1234/v1/chat/completions"
        val localModel = prefs.getString("local_llm_model", "") ?: ""

        val errorMsg = "Sage is taking a nap! Check your API keys in Settings. 😴"

        when {
            provider.startsWith("Claude", ignoreCase = true) -> {
                if (claudeKey.isNotBlank()) {
                    callClaude(claudeKey, prompt) ?: errorMsg
                } else errorMsg
            }
            provider.startsWith("Gemini", ignoreCase = true) -> {
                if (geminiKey.isNotBlank()) {
                    callGemini(geminiKey, prompt) ?: errorMsg
                } else errorMsg
            }
            provider.startsWith("Local", ignoreCase = true) -> {
                callLocalLLM(localUrl, localModel, prompt) ?: errorMsg
            }
            else -> {
                // Auto (Claude -> OpenAI -> Local)
                if (claudeKey.isNotBlank()) {
                    val res = callClaude(claudeKey, prompt)
                    if (res != null) return@withContext res
                }
                if (geminiKey.isNotBlank()) {
                    val res = callGemini(geminiKey, prompt)
                    if (res != null) return@withContext res
                }
                callLocalLLM(localUrl, localModel, prompt) ?: errorMsg
            }
        }
    }

    suspend fun testProvider(context: Context, which: String): String = withContext(Dispatchers.IO) {
        when (which) {
            "gemini" -> {
                val key = SageKeyStore.get(context, SageKeyStore.GEMINI_KEY)
                when {
                    key.isBlank() -> "Gemini: no key saved"
                    callGemini(key, "Reply with exactly: OK") != null -> "Gemini: WORKING"
                    else -> "Gemini: FAILED - " + lastError.ifBlank { "check the key" }
                }
            }
            "claude" -> {
                val key = SageKeyStore.get(context, SageKeyStore.CLAUDE_KEY)
                when {
                    key.isBlank() -> "Claude: no key saved"
                    callClaude(key, "Reply with exactly: OK") != null -> "Claude: WORKING"
                    else -> "Claude: FAILED - " + lastError.ifBlank { "check the key" }
                }
            }
            "local" -> {
                val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
                val chatUrl = prefs.getString("local_llm_url", "http://10.0.2.2:1234/v1/chat/completions") ?: ""
                val modelsUrl = chatUrl.removeSuffix("/chat/completions") + "/models"
                try {
                    val conn = URL(modelsUrl).openConnection() as HttpURLConnection
                    conn.connectTimeout = 4000
                    conn.readTimeout = 4000
                    if (conn.responseCode == 200) "Local: WORKING" else "Local: FAILED - server answered " + conn.responseCode
                } catch (e: Exception) {
                    "Local: FAILED - not reachable (is LM Studio running?)"
                }
            }
            else -> ""
        }
    }

    private fun callClaude(apiKey: String, prompt: String): String? {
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
                put("system", SYSTEM_PROMPT)
                put("messages", JSONArray().apply {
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
                    val firstContent = contentArray.optJSONObject(0)
                    firstContent?.optString("text")
                } else null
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

    private fun callGemini(apiKey: String, prompt: String): String? {
        var result = callGeminiOnce(apiKey, prompt)
        var attempt = 0
        while (result == null && attempt < 2 && (lastError.startsWith("HTTP 503") || lastError.startsWith("HTTP 429"))) {
            attempt++
            try { Thread.sleep(if (attempt == 1) 2000L else 5000L) } catch (e: InterruptedException) { break }
            result = callGeminiOnce(apiKey, prompt)
        }
        return result
    }

    private fun callGeminiOnce(apiKey: String, prompt: String): String? {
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
                        put(JSONObject().apply { put("text", SYSTEM_PROMPT) })
                    })
                })
                put("contents", JSONArray().apply {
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
                if (text.isNullOrBlank()) null else text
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

    private fun callLocalLLM(urlStr: String, modelName: String, prompt: String): String? {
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
                put("max_tokens", 500)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", SYSTEM_PROMPT)
                    })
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
                    message?.optString("content")
                } else null
            } else {
                conn.disconnect()
                null
            }
        } catch (e: Exception) {
            null
        }
    }
}

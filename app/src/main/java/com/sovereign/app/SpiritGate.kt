package com.sovereign.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class AppRequestInfo(
    val appName: String,
    val packageName: String,
    val certFingerprint: String,
    val scopes: List<String>,
    val reason: String
)

enum class GateDecision { ONCE, ALWAYS, DENY }

object SpiritGate {

    private val sessionGrants = mutableSetOf<Pair<String, String>>()

    suspend fun requestAccess(
        context: Context,
        pkg: String,
        scopes: List<String>,
        reason: String,
        showPrompt: suspend (AppRequestInfo) -> GateDecision
    ): String = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val spiritEnabled = prefs.getBoolean("spirit_link_enabled", true)
        if (!spiritEnabled) {
            return@withContext "err spirit-disabled"
        }

        val now = System.currentTimeMillis()
        val denialKey = tr(R.string.sg_spirit_denials, pkg)
        val rawDenials = prefs.getString(denialKey, null) ?: ""
        val denialTimestamps = rawDenials.split(",")
            .mapNotNull { it.trim().toLongOrNull() }
            .filter { now - it < 3600000L }

        if (denialTimestamps.size >= 3) {
            return@withContext "err rate-limited"
        }

        val certHash = getCertHash(context, pkg) ?: return@withContext "err app-not-found"

        val neededScopes = scopes.filter { Pair(pkg, it) !in sessionGrants }
        if (neededScopes.isEmpty()) {
            return@withContext "ok granted"
        }

        var allGranted = true
        for (scope in neededScopes) {
            val res = SovereignBridge.authorize(context, pkg, certHash, scope)
            if (res == "err spirit-disabled" || res == "err degraded-mode" || res == "err unknown-command") {
                return@withContext res
            }
            if (res != "ok granted") {
                allGranted = false
            }
        }

        if (allGranted) {
            return@withContext "ok granted"
        }

        val pm = context.packageManager
        val appName = try {
            val appInfo = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (e: Exception) {
            pkg
        }

        val shortCert = certHash.take(16)
        val reqInfo = AppRequestInfo(
            appName = appName,
            packageName = pkg,
            certFingerprint = shortCert,
            scopes = neededScopes,
            reason = reason
        )

        val decision = showPrompt(reqInfo)

        when (decision) {
            GateDecision.ONCE -> {
                neededScopes.forEach { sessionGrants.add(Pair(pkg, it)) }
                "ok granted"
            }
            GateDecision.ALWAYS -> {
                val storeJson = SovereignBridge.policyRead(context)
                val updatedJson = mergeScopesToDaemonStore(storeJson, pkg, certHash, neededScopes, now)
                val writeRes = SovereignBridge.policyWrite(context, updatedJson)
                if (writeRes.startsWith("err unknown-command")) {
                    return@withContext "err unknown-command"
                }

                var reCheckOk = true
                for (scope in neededScopes) {
                    val res = SovereignBridge.authorize(context, pkg, certHash, scope)
                    if (res != "ok granted") {
                        reCheckOk = false
                    }
                }
                if (reCheckOk) "ok granted" else "err authorization-failed"
            }
            GateDecision.DENY -> {
                val newDenials = (denialTimestamps + now).joinToString(",")
                prefs.edit().putString(denialKey, newDenials).apply()
                "err denied"
            }
        }
    }

    private fun mergeScopesToDaemonStore(
        storeJson: String,
        pkg: String,
        certHash: String,
        newScopes: List<String>,
        now: Long
    ): String {
        val rootObj = try {
            if (storeJson.isNotBlank() && storeJson.startsWith("{")) {
                JSONObject(storeJson)
            } else {
                JSONObject().apply { put("version", 1); put("grants", JSONArray()) }
            }
        } catch (e: Exception) {
            JSONObject().apply { put("version", 1); put("grants", JSONArray()) }
        }

        val grantsArray = rootObj.optJSONArray("grants") ?: JSONArray().also { rootObj.put("grants", it) }
        var foundIndex = -1
        var existingGrant: JSONObject? = null

        for (i in 0 until grantsArray.length()) {
            val obj = grantsArray.optJSONObject(i) ?: continue
            if (obj.optString("package") == pkg) {
                foundIndex = i
                existingGrant = obj
                break
            }
        }

        val tier1And2 = listOf("stats.read", "device.info", "modules.list", "apps.freeze", "apps.debloat", "settings.write", "modules.toggle")
        val currentScopes = mutableListOf<String>()

        if (existingGrant != null) {
            val jsonScopes = existingGrant.optJSONArray("scopes")
            if (jsonScopes != null) {
                for (j in 0 until jsonScopes.length()) {
                    val s = jsonScopes.optString(j)
                    if (s.isNotBlank()) currentScopes.add(s)
                }
            }
        } else {
            currentScopes.addAll(tier1And2)
        }

        val mergedScopes = (currentScopes + newScopes).distinct()
        val firstGranted = existingGrant?.optLong("firstGranted", now) ?: now

        val grantObj = JSONObject().apply {
            put("package", pkg)
            put("cert", certHash)
            put("scopes", JSONArray(mergedScopes))
            put("dangerous", false)
            put("mode", "allow")
            put("firstGranted", firstGranted)
            put("lastUsed", now)
            put("connections", (existingGrant?.optInt("connections", 0) ?: 0) + 1)
        }

        if (foundIndex >= 0) {
            grantsArray.put(foundIndex, grantObj)
        } else {
            grantsArray.put(grantObj)
        }

        return rootObj.toString()
    }
}

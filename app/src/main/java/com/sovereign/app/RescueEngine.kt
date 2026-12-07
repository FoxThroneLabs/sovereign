package com.sovereign.app

import android.util.Log
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * App side of sovereignd's bootloop rescue (daemon v0.9.0, rescue.rs).
 *
 * Verbs (all allowed while the daemon is degraded):
 *  - `rescue-status` → `ok {json}`
 *  - `rescue-clear none|all|except-suspect` → `ok cleared reenabled=a,b`
 *  - `rescue-arm` → `ok armed` (skip modules on the next boot)
 */
object RescueEngine {
    private const val TAG = "RescueEngine"

    data class Record(
        val reason: String,
        val at: Long,
        val failedBoots: Int,
        val suspectId: String?,
        val suspectStage: String?,
        val completedPhase: String?,
        val autoDisabled: List<String>,
        val kmsgSaved: Boolean
    )

    data class Status(
        /** Rescue's own flag, or the legacy Core-module flag, or the daemon's live state. */
        val degraded: Boolean,
        /** Null when the counter file is unreadable (rescue treats that as a trip). */
        val bootCount: Int?,
        val skipNextBoot: Boolean,
        val record: Record?,
        val timeoutDisabled: List<String>
    )

    enum class ClearMode(val arg: String) {
        NONE("none"), ALL("all"), EXCEPT_SUSPECT("except-suspect")
    }

    /** Parses the payload of a `rescue-status` reply (with or without the `ok ` prefix). */
    fun parseStatus(reply: String): Status? {
        val text = reply.trim()
        if (text.startsWith("err")) return null
        return try {
            val o = JsonParser.parseString(text.removePrefix("ok").trim()).asJsonObject
            val degraded = o.bool("degraded") || o.bool("legacy_degraded") || o.bool("daemon_degraded")
            Status(
                degraded = degraded,
                bootCount = o.get("boot_count")?.takeUnless { it.isJsonNull }?.asInt,
                skipNextBoot = o.bool("skip_next_boot"),
                record = o.get("record")?.takeIf { it.isJsonObject }?.asJsonObject?.let(::parseRecord),
                timeoutDisabled = o.strings("timeout_disabled")
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun parseRecord(r: JsonObject) = Record(
        reason = r.str("reason") ?: "unknown",
        at = r.get("at")?.takeUnless { it.isJsonNull }?.asLong ?: 0L,
        failedBoots = r.get("failed_boots")?.takeUnless { it.isJsonNull }?.asInt ?: 0,
        suspectId = r.str("suspect_id"),
        suspectStage = r.str("suspect_stage"),
        completedPhase = r.str("completed_phase"),
        autoDisabled = r.strings("auto_disabled"),
        kmsgSaved = r.bool("kmsg_saved")
    )

    /** Modules re-enabled by a `rescue-clear` reply, or null if it failed. */
    fun parseClearReply(reply: String?): List<String>? {
        val t = reply?.trim() ?: return null
        if (!t.startsWith("ok cleared")) return null
        val list = t.substringAfter("reenabled=", "")
        return list.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Plain-language reason for the banner. */
    fun describeReason(reason: String): String = when (reason) {
        "boot-counter" -> "the phone failed to finish booting 3 times in a row"
        "counter-unreadable" -> "the boot counter could not be read"
        "volume-down" -> "volume-down was held during boot"
        "flag-file" -> "\"next boot safe\" was switched on"
        else -> reason
    }

    // ---- daemon calls (blocking: call from Dispatchers.IO) ----

    fun status(): Status? {
        val resp = SovereignSu.daemonCommand("rescue-status") ?: return null
        return parseStatus(resp).also {
            if (it == null) Log.e(TAG, "rescue-status: unexpected reply: $resp")
        }
    }

    fun clear(mode: ClearMode): List<String>? =
        parseClearReply(SovereignSu.daemonCommand("rescue-clear ${mode.arg}"))

    fun armNextBootSafe(): Boolean =
        SovereignSu.daemonCommand("rescue-arm")?.trim() == "ok armed"

    // ---- Gson helpers ----

    private fun JsonObject.bool(key: String): Boolean =
        get(key)?.let { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean } ?: false

    private fun JsonObject.str(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.strings(key: String): List<String> =
        get(key)?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?.mapNotNull { e -> e.takeIf { it.isJsonPrimitive }?.asString }
            ?: emptyList()
}

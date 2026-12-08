package com.sovereign.app

/**
 * Pure logic for the Battery Guardian Doze-delay controls.
 *
 * The Guardian reads/writes Android's `device_idle_constants` global setting
 * (a comma-separated key=value string) through the shell lane. Two of its keys
 * are the user-facing delays:
 *  - light_after_inactive_to  -> "Light Doze delay"
 *  - idle_after_inactive_to   -> "Deep Doze delay"
 * Values in the setting are milliseconds; the UI works in whole minutes.
 *
 * "Stock" for a key means the key is ABSENT from the string, so Android's
 * compiled default applies (light 4 min, deep 30 min — the light default was
 * read live off panther's dumpsys deviceidle, the deep default is AOSP's).
 * Setting a control to its stock value therefore REMOVES the key again.
 */
object DozeTiming {
    const val LIGHT_KEY = "light_after_inactive_to"
    const val DEEP_KEY = "idle_after_inactive_to"

    const val STOCK_LIGHT_MIN = 4
    const val STOCK_DEEP_MIN = 30
    const val AGGRO_MIN = 1

    const val MIN_MINUTES = 1
    const val MAX_MINUTES = 240

    /** Slider stops, in minutes. Contains the stock values (4, 30) and the
     *  aggressive value (1) so both can sit exactly on the track. */
    val STOPS_MIN: List<Int> = listOf(1, 2, 4, 5, 10, 15, 30, 45, 60, 90, 120, 180, 240)

    /** The exact string the pre-slider "Make Doze aggressive" toggle wrote,
     *  plus the light key at the same 1 minute, so the preset moves BOTH
     *  controls to the aggressive value. */
    const val AGGRO_STRING =
        "inactive_to=60000,motion_inactive_to=60000,idle_after_inactive_to=60000," +
            "light_after_inactive_to=60000,sensing_to=0,locating_to=0"

    /** Canonical key order for serialized strings (matches the order the
     *  aggressive preset has always used); unknown keys follow alphabetically. */
    private val KEY_ORDER = listOf(
        "inactive_to", "motion_inactive_to", "idle_after_inactive_to",
        "light_after_inactive_to", "sensing_to", "locating_to"
    )

    fun minutesToMs(minutes: Int): Long = minutes * 60_000L

    fun msToMinutes(ms: Long): Int = (ms / 60_000L).toInt()

    /** Parse a `settings get global device_idle_constants` result.
     *  "null", blank, and junk segments yield no entries. */
    fun parseConstants(raw: String?): Map<String, Long> {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty() || s == "null") return emptyMap()
        val out = LinkedHashMap<String, Long>()
        for (part in s.split(',')) {
            val kv = part.split('=', limit = 2)
            if (kv.size != 2) continue
            val value = kv[1].trim().toLongOrNull() ?: continue
            out[kv[0].trim()] = value
        }
        return out
    }

    fun serializeConstants(map: Map<String, Long>): String {
        val ordered = KEY_ORDER.filter { it in map } +
            map.keys.filter { it !in KEY_ORDER }.sorted()
        return ordered.joinToString(",") { "$it=${map[it]}" }
    }

    /** The effective delay in minutes for a control: the override value if
     *  present, otherwise the stock default. */
    fun effectiveMinutes(map: Map<String, Long>, key: String, stockMin: Int): Int =
        map[key]?.let { msToMinutes(it) } ?: stockMin

    /** Index of the stop nearest to [minutes] (ties go to the lower stop). */
    fun nearestStopIndex(minutes: Int): Int {
        var best = 0
        var bestDist = Int.MAX_VALUE
        for ((i, stop) in STOPS_MIN.withIndex()) {
            val d = kotlin.math.abs(stop - minutes)
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        return best
    }

    fun stopIndexOf(minutes: Int): Int = STOPS_MIN.indexOf(minutes)

    /** Parse a typed-in minute value: whole minutes within range, else null. */
    fun parseTypedMinutes(text: String): Int? {
        val v = text.trim().toIntOrNull() ?: return null
        return if (v in MIN_MINUTES..MAX_MINUTES) v else null
    }

    /** The preset is "on" only when BOTH controls sit at the aggressive value. */
    fun isAggressive(lightMin: Int, deepMin: Int): Boolean =
        lightMin == AGGRO_MIN && deepMin == AGGRO_MIN

    /**
     * The constants map after the user sets both controls. A control set to
     * its stock value removes its key (stock = key absent); any other keys
     * already in the string (e.g. the preset's inactive_to) are preserved.
     */
    fun withControlValues(
        current: Map<String, Long>,
        lightMin: Int,
        deepMin: Int
    ): Map<String, Long> {
        val m = LinkedHashMap(current)
        if (lightMin == STOCK_LIGHT_MIN) m.remove(LIGHT_KEY) else m[LIGHT_KEY] = minutesToMs(lightMin)
        if (deepMin == STOCK_DEEP_MIN) m.remove(DEEP_KEY) else m[DEEP_KEY] = minutesToMs(deepMin)
        return m
    }

    /** The shell command that applies [map]: delete (pure stock) when empty. */
    fun applyCommand(map: Map<String, Long>): String =
        if (map.isEmpty()) "settings delete global device_idle_constants"
        else "settings put global device_idle_constants ${serializeConstants(map)}"
}

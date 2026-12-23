package com.sovereign.app

import android.content.Context

/**
 * Display-time localization for computed status VALUES (root state, SELinux mode,
 * battery health, Foxlink/Spirit status, Zygisk, etc.).
 *
 * The raw English tokens are kept everywhere in logic (comparisons, SupportBundle,
 * enum labels); this only translates the string at the moment it is shown, so no
 * control flow changes. Unknown input is returned unchanged.
 */
fun locStatus(ctx: Context, raw: String): String {
    if (raw.isEmpty() || raw == "—") return raw

    val exact: Int? = when (raw) {
        // Root status words
        "SOVEREINED" -> R.string.sv_sovereined
        "Ruled by Others" -> R.string.sv_ruled_by_others
        "not rooted" -> R.string.sv_not_rooted
        "Connected by Foxlink" -> R.string.sv_connected_by_foxlink
        // SELinux
        "Enforcing" -> R.string.sv_enforcing
        "Permissive" -> R.string.sv_permissive
        // Zygisk
        "ON" -> R.string.sv_on
        "OFF" -> R.string.sv_off
        "ON (ZygiskNext)" -> R.string.sv_on_zygisknext
        // Boot parser / generic
        "Ready" -> R.string.sv_ready
        "Running" -> R.string.sv_running
        "Not Running" -> R.string.sv_not_running
        "Running (Sovereign)" -> R.string.sv_running_sovereign
        // Battery health
        "Good" -> R.string.sv_good
        "Overheat" -> R.string.sv_overheat
        "Dead" -> R.string.sv_dead
        "Over Voltage" -> R.string.sv_over_voltage
        "Cold" -> R.string.sv_cold
        "Failure" -> R.string.sv_failure
        "Unknown" -> R.string.sv_unknown
        // Foxlink / wireless status
        "Connected" -> R.string.sv_connected
        "Paired" -> R.string.sv_paired
        "Connecting" -> R.string.sv_connecting
        "Pairing" -> R.string.sv_pairing
        "Searching" -> R.string.sv_searching
        "Found" -> R.string.sv_found
        "Failed" -> R.string.sv_failed
        "Pairing lost" -> R.string.sv_pairing_lost
        "Interrupted" -> R.string.sv_interrupted
        "Not paired" -> R.string.sv_not_paired
        else -> null
    }
    if (exact != null) return ctx.getString(exact)

    // Compound values: localize the English fragment, keep the rest (provider name, level).
    if (raw.startsWith("it's rooted")) {
        return raw.replaceFirst("it's rooted", ctx.getString(R.string.sv_its_rooted))
    }
    if (raw.endsWith(" detected")) {
        return raw.removeSuffix(" detected") + ctx.getString(R.string.sv_suffix_detected)
    }
    if (raw.endsWith(" charging")) {
        return raw.removeSuffix(" charging") + ctx.getString(R.string.sv_suffix_charging)
    }
    return raw
}

/** Display label for a quick-toggle whose internal key stays English (used in when-branches). */
fun toggleLabel(ctx: Context, key: String): String {
    val res: Int? = when (key) {
        "Night" -> R.string.tg_night
        "Hide Root" -> R.string.tg_hide_root
        "Freeze" -> R.string.tg_freeze
        "Saver" -> R.string.tg_saver
        "Cooling" -> R.string.tg_cooling
        "Sync" -> R.string.tg_sync
        "Location" -> R.string.tg_location
        "Spaces" -> R.string.tg_spaces
        "Charge" -> R.string.tg_charge
        "Data Saver" -> R.string.tg_data_saver
        "Perf" -> R.string.tg_perf
        else -> null // Doze, AdBlock, DND, SELinux stay as-is (brand/acronym)
    }
    return if (res != null) ctx.getString(res) else key
}

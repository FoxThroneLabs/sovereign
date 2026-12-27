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
        // Battery / thermal / network / misc words shown raw by status rows
        "Charging" -> R.string.sai2_charging
        "Discharging" -> R.string.sai2_discharging
        "Full" -> R.string.sai2_full
        "Not charging" -> R.string.tf_not_charging
        "None" -> R.string.st_none
        "Light" -> R.string.tf2_light
        "Moderate" -> R.string.tf2_moderate
        "Severe" -> R.string.st_severe
        "Critical" -> R.string.st_critical
        "Emergency" -> R.string.st_emergency
        "Shutdown imminent" -> R.string.st_shutdown_imminent
        "Mobile data" -> R.string.tw_mobile_data
        "Not running" -> R.string.sv_not_running_2
        "Not connected" -> R.string.fz_not_connected
        "Custom" -> R.string.sov2_custom
        "Stock" -> R.string.sov2_stock
        "Revoked" -> R.string.st_revoked
        "Install" -> R.string.ff_install
        "All" -> R.string.st_all
        "Pending" -> R.string.st_pending
        "Play links" -> R.string.st_play_links
        "Checking..." -> R.string.st_checking
        "Off" -> R.string.tw_off
        "On" -> R.string.on
        "Granted" -> R.string.st_granted
        "Denied" -> R.string.st_denied
        "Never asked" -> R.string.st_never_asked
        "Partial" -> R.string.st_partial
        "Live" -> R.string.st_live
        "Planned" -> R.string.sv_planned
        "Unavailable" -> R.string.rc_unavailable
        "Update available" -> R.string.st_update_available
        "Up to date" -> R.string.st_up_to_date
        "Reachable" -> R.string.st_reachable
        "Yes" -> R.string.yes
        "No" -> R.string.st_no
        "Not checked yet" -> R.string.st_not_checked_yet
        "Auto (Claude → Groq → Local)" -> R.string.st_ai_auto
        "Claude only" -> R.string.st_ai_claude_only
        "Groq only (free tier)" -> R.string.st_ai_groq_only
        "Local only" -> R.string.st_ai_local_only
        "Shutdown" -> R.string.st_shutdown_imminent
        "Location" -> R.string.tg_location
        "Contacts" -> R.string.gd_perm_contacts
        "Camera" -> R.string.sl_camera
        "Microphone" -> R.string.sl_microphone
        "Not Found" -> R.string.sv_not_found
        "Phone" -> R.string.auto_phone
        "Unplugged" -> R.string.auto_unplugged
        "Fully charged" -> R.string.auto_fully_charged
        "On charger · not charging" -> R.string.auto_on_charger_not_charging
        "No targets" -> R.string.auto_no_targets
        "Text messages" -> R.string.auto_text_messages
        "Call log" -> R.string.auto_call_log
        "Photos & files" -> R.string.auto_photos_files
        "Body sensors" -> R.string.auto_body_sensors
        "Patched & verified" -> R.string.auto_patched_verified
        "Co-Founder" -> R.string.auto_co_founder
        "Check failed" -> R.string.vh_check_failed
        else -> null
    }
    if (exact != null) return ctx.getString(exact)

    // Compound values: localize the English fragment, keep the rest (provider name, level).
    if (raw.startsWith("Update available: ")) {
        return ctx.getString(R.string.st_update_available) + ": " + raw.removePrefix("Update available: ")
    }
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

/** Display label for a When->Do trigger whose internal key stays English. */
fun whenDoTriggerLabel(ctx: Context, key: String): String = when (key) {
    "battery<=20" -> ctx.getString(R.string.fp_trig_bat20)
    "battery<=30" -> ctx.getString(R.string.fp_trig_bat30)
    "battery<=50" -> ctx.getString(R.string.fp_trig_bat50)
    "charging" -> ctx.getString(R.string.fp_trig_charging)
    "not_charging" -> ctx.getString(R.string.fp_trig_not_charging)
    else -> key
}

/** Display label for a When->Do action whose internal key stays English. */
fun whenDoActionLabel(ctx: Context, key: String): String = when (key) {
    "dnd_on" -> ctx.getString(R.string.fp_act_dnd_on)
    "dnd_off" -> ctx.getString(R.string.fp_act_dnd_off)
    "saver_on" -> ctx.getString(R.string.fp_act_saver_on)
    "saver_off" -> ctx.getString(R.string.fp_act_saver_off)
    "night_on" -> ctx.getString(R.string.fp_act_night_on)
    "night_off" -> ctx.getString(R.string.fp_act_night_off)
    "sync_on" -> ctx.getString(R.string.fp_act_sync_on)
    "sync_off" -> ctx.getString(R.string.fp_act_sync_off)
    else -> key
}

/** Tab title in the app's language. The English title stays the key (the egg hunt looks doors up by it). */
fun headerText(title: String): String = when (title) {
    "MODULES" -> tr(R.string.nav_modules).uppercase()
    "BOOST" -> tr(R.string.nav_boost).uppercase()
    "THRONE" -> tr(R.string.nav_throne).uppercase()
    "TOOLS" -> tr(R.string.nav_tools).uppercase()
    "SETTINGS" -> tr(R.string.nav_settings).uppercase()
    else -> title
}

/** Short bottom-bar labels, in tab order. */
fun navShortLabels(): List<String> = listOf(
    R.string.nav_home, R.string.nav_boost, R.string.nav_modules, R.string.nav_throne, R.string.nav_spirit,
    R.string.nav_tools, R.string.nav_settings, R.string.nav_tweaks, R.string.nav_designs,
).map { tr(it).uppercase() }

/** Display label for an Awakened switch; the English code stays the key. */
fun questLabel(ctx: Context, code: String): String = when (code) {
    "PERF" -> toggleLabel(ctx, "Perf")
    "FREEZE" -> toggleLabel(ctx, "Freeze")
    "SPACE" -> toggleLabel(ctx, "Spaces")
    "NIGHT" -> toggleLabel(ctx, "Night")
    "SAVER" -> toggleLabel(ctx, "Saver")
    "COOL" -> toggleLabel(ctx, "Cooling")
    "SYNC" -> toggleLabel(ctx, "Sync")
    "CHARGE" -> toggleLabel(ctx, "Charge")
    "SECURITY" -> tr(R.string.auto_security)
    else -> code
}.uppercase()

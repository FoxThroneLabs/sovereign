package com.sovereign.app

import android.content.Context
import android.content.pm.ApplicationInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Root Profiles — KernelSU's "App Profile" idea, built on the levers Sovereign's
 * Magisk engine can actually ENFORCE per app, so a profile is a dial, not a
 * decoration.
 *
 * KernelSU's App Profile can drop Linux capabilities and switch the SELinux
 * domain of each root app, because KernelSU enforces that inside its kernel
 * module. Sovereign's phones are rooted by the forked Magisk engine (a su daemon
 * reading magisk.db), which has no per-app capability or SELinux-domain control:
 * its `policies` row is only uid / policy / until / logging / notification. So
 * this feature deliberately does NOT offer capability dropping or domain
 * switching — a toggle that doesn't enforce would be a lie. What the Magisk
 * engine does enforce, and what a Root Profile here bundles, is real:
 *
 *   - grant:   ALLOW (rooted), DENY (blocked), or ASK (undecided + watched, so
 *              the next su request can prompt)
 *   - expiry:  a timed ALLOW that magiskd stops honoring after N hours
 *   - hide:    add every process of the app to Magisk's DenyList, so it can't
 *              see root or module changes (banking / payment apps)
 *   - notify:  turn magiskd's su-request notification on for the app
 *
 * A [Template] is a named preset of those four settings. The point is to apply
 * one preset to many apps at once ("lock down every banking app", "trust my
 * automation apps forever"), which is the workflow KernelSU's templates gave and
 * Sovereign lacked.
 *
 * [RootProfilesCore] is pure (no Android, unit-tested): it serializes templates
 * and, given an app's current engine state, computes the exact list of engine
 * actions needed to bring that app to a template. [RootProfiles] is the thin I/O
 * layer that reads the current state from [MagiskGrants] / [MagiskDenyList],
 * runs the plan, and persists templates + per-app assignments. All of it is
 * Magisk-engine only; the daemon and kernel lanes have no expiry/DenyList, so
 * the UI gates to the Magisk backend.
 *
 * The companion read-only view is [CapabilityCore]: it decodes the capability
 * mask and SELinux context of an app's live root process from /proc, so a user
 * can SEE what an app's root is really using even though the engine can't cap it.
 */
object RootProfilesCore {

    /** How a profile wants an app's root request answered. */
    enum class Grant { ALLOW, DENY, ASK }

    /**
     * A named preset of the four enforceable per-app settings.
     *
     * [id] is a stable slug (used as the key an app is assigned to); [name] is
     * what the user sees. [expiryHours] applies only when [grant] is ALLOW; 0
     * means "forever". [builtIn] marks the shipped starter presets, which can be
     * applied but not edited or deleted.
     */
    data class Template(
        val id: String,
        val name: String,
        val grant: Grant,
        val expiryHours: Int = 0,
        val hideModules: Boolean = false,
        val notify: Boolean = false,
        val builtIn: Boolean = false,
    )

    /** One app's current state in the Magisk engine, as read by [RootProfiles]. */
    data class AppState(
        /** Magisk policy int: ALLOW=2, DENY=1, QUERY=0 (see [MagiskGrants]). */
        val policy: Int,
        /** Expiry epoch seconds of an active timed ALLOW; 0 = forever / none. */
        val untilSec: Long = 0L,
        /** The app has at least one process on the DenyList. */
        val hidden: Boolean = false,
        /** magiskd's su-request notification is on for the app. */
        val watched: Boolean = false,
    )

    /** One engine change [plan] asks for. [RootProfiles] turns each into a call. */
    sealed class Action {
        /** Write the app's policy row. [untilSec] 0 = forever. */
        data class SetPolicy(val policy: Int, val untilSec: Long) : Action()
        /** Add the app to the DenyList ([add] true) or remove it. */
        data class Deny(val add: Boolean) : Action()
        /** Turn su-request notification on for the app. */
        object WatchOn : Action()
    }

    // ---- name validation & slugs -------------------------------------------

    private const val NAME_MAX = 40
    private val SLUG_SAFE = Regex("[^a-z0-9]+")

    /** A template name is non-blank, not too long, and not only whitespace. */
    fun validName(name: String): Boolean {
        val t = name.trim()
        return t.isNotEmpty() && t.length <= NAME_MAX
    }

    /**
     * A stable id for a user template, derived from its name. Collisions with an
     * existing id (or a built-in) get a numeric suffix so every template keeps a
     * unique key. Built-in ids are fixed and never pass through here.
     */
    fun slug(name: String, taken: Set<String>): String {
        val base = name.trim().lowercase().replace(SLUG_SAFE, "-").trim('-').take(NAME_MAX)
            .ifEmpty { "profile" }
        if (base !in taken) return base
        var n = 2
        while ("$base-$n" in taken) n++
        return "$base-$n"
    }

    // ---- JSON persistence ---------------------------------------------------

    fun templateToJson(t: Template): JSONObject = JSONObject().apply {
        put("id", t.id)
        put("name", t.name)
        put("grant", t.grant.name)
        put("expiryHours", t.expiryHours)
        put("hide", t.hideModules)
        put("notify", t.notify)
    }

    /** Null when the object is missing a field or carries a bad value. */
    fun parseTemplate(o: JSONObject): Template? {
        val id = o.optString("id").trim().ifEmpty { return null }
        val name = o.optString("name").trim().ifEmpty { return null }
        val grant = try {
            Grant.valueOf(o.optString("grant"))
        } catch (e: Exception) {
            return null
        }
        return Template(
            id = id,
            name = name,
            grant = grant,
            expiryHours = o.optInt("expiryHours", 0).coerceAtLeast(0),
            hideModules = o.optBoolean("hide", false),
            notify = o.optBoolean("notify", false),
            builtIn = false,
        )
    }

    /** Serialize only the user's templates; built-ins are re-added on load. */
    fun templatesToJson(list: List<Template>): String {
        val arr = JSONArray()
        list.filter { !it.builtIn }.forEach { arr.put(templateToJson(it)) }
        return arr.toString()
    }

    fun parseTemplates(json: String): List<Template> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { parseTemplate(it) }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun assignmentsToJson(map: Map<String, String>): String {
        val o = JSONObject()
        map.forEach { (pkg, id) -> o.put(pkg, id) }
        return o.toString()
    }

    fun parseAssignments(json: String): Map<String, String> {
        if (json.isBlank()) return emptyMap()
        return try {
            val o = JSONObject(json)
            o.keys().asSequence().associateWith { o.optString(it) }.filterValues { it.isNotEmpty() }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    // ---- starter presets ----------------------------------------------------

    /**
     * The shipped presets. Chosen to cover the common intents: full trust, a
     * time-boxed grant, "make it ask me", and "no root and hidden" for apps that
     * must never see root. These can be applied to apps but not edited/deleted.
     */
    fun starterTemplates(): List<Template> = listOf(
        Template("trusted", "Trusted (root forever)", Grant.ALLOW, 0, false, false, builtIn = true),
        Template("session", "One hour, then re-ask", Grant.ALLOW, 1, false, true, builtIn = true),
        Template("ask", "Ask every time", Grant.ASK, 0, false, true, builtIn = true),
        Template("locked", "No root, and hidden", Grant.DENY, 0, true, false, builtIn = true),
    )

    /** Built-ins first, then user templates, with any id clash resolved to the user one dropped. */
    fun allTemplates(user: List<Template>): List<Template> {
        val builtIns = starterTemplates()
        val ids = builtIns.map { it.id }.toMutableSet()
        val extra = user.filter { it.id !in ids }.onEach { ids.add(it.id) }
        return builtIns + extra
    }

    // ---- the plan -----------------------------------------------------------

    /**
     * The exact engine actions to bring [cur] to [t], given [nowSec]. Empty when
     * the app already matches the template, so callers can show "already applied"
     * and skip work. Deterministic and side-effect free — this is the tested
     * brain of the feature.
     *
     * Expiry handling is idempotent: a timed ALLOW whose window is still in the
     * future counts as satisfied (re-applying does not restart the clock); only a
     * missing, forever, or lapsed grant gets a fresh window.
     */
    fun plan(t: Template, cur: AppState, nowSec: Long): List<Action> {
        val out = ArrayList<Action>()

        when (t.grant) {
            Grant.ALLOW -> {
                val wantForever = t.expiryHours <= 0
                val satisfied = cur.policy == MagiskGrants.ALLOW &&
                    (if (wantForever) cur.untilSec == 0L else cur.untilSec > nowSec)
                if (!satisfied) {
                    val until = if (wantForever) 0L else nowSec + t.expiryHours.toLong() * 3600L
                    out.add(Action.SetPolicy(MagiskGrants.ALLOW, until))
                }
            }
            Grant.DENY -> {
                if (cur.policy != MagiskGrants.DENY) out.add(Action.SetPolicy(MagiskGrants.DENY, 0L))
            }
            Grant.ASK -> {
                if (cur.policy != MagiskGrants.QUERY) out.add(Action.SetPolicy(MagiskGrants.QUERY, 0L))
            }
        }

        if (t.hideModules != cur.hidden) out.add(Action.Deny(add = t.hideModules))

        // ASK is only meaningful if the app is watched, so a request can reach us.
        val wantWatch = t.notify || t.grant == Grant.ASK
        if (wantWatch && !cur.watched) out.add(Action.WatchOn)

        return out
    }

    /** True when the app already matches the template. */
    fun isApplied(t: Template, cur: AppState, nowSec: Long): Boolean = plan(t, cur, nowSec).isEmpty()
}

/**
 * The I/O side of Root Profiles: reads an app's current Magisk-engine state,
 * runs [RootProfilesCore.plan], executes each action through the existing
 * [MagiskGrants] / [MagiskDenyList] helpers, and persists the user's templates
 * and per-app template assignments in prefs.
 *
 * Magisk engine only. Expiry and the DenyList are Magisk features; on the daemon
 * or kernel lanes this reports no templates can be applied and the UI hides it.
 */
object RootProfiles {
    private const val PREFS = "sovereign_prefs"
    private const val TEMPLATES_PREF = "root_profile_templates"
    private const val ASSIGN_PREF = "root_profile_assignments"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---- templates ----------------------------------------------------------

    /** The user's saved templates (built-ins are added by [RootProfilesCore.allTemplates]). */
    fun userTemplates(context: Context): List<RootProfilesCore.Template> =
        RootProfilesCore.parseTemplates(prefs(context).getString(TEMPLATES_PREF, "") ?: "")

    fun allTemplates(context: Context): List<RootProfilesCore.Template> =
        RootProfilesCore.allTemplates(userTemplates(context))

    private fun saveUserTemplates(context: Context, list: List<RootProfilesCore.Template>) {
        prefs(context).edit()
            .putString(TEMPLATES_PREF, RootProfilesCore.templatesToJson(list))
            .apply()
    }

    /** Create or replace a user template from the editor. Returns the stored template. */
    fun saveTemplate(
        context: Context,
        existingId: String?,
        name: String,
        grant: RootProfilesCore.Grant,
        expiryHours: Int,
        hideModules: Boolean,
        notify: Boolean,
    ): RootProfilesCore.Template? {
        if (!RootProfilesCore.validName(name)) return null
        val user = userTemplates(context).toMutableList()
        val id = existingId?.takeIf { eid -> user.any { it.id == eid } }
            ?: RootProfilesCore.slug(name, (allTemplates(context).map { it.id }).toSet())
        val t = RootProfilesCore.Template(
            id = id, name = name.trim(), grant = grant,
            expiryHours = if (grant == RootProfilesCore.Grant.ALLOW) expiryHours.coerceAtLeast(0) else 0,
            hideModules = hideModules, notify = notify, builtIn = false,
        )
        val idx = user.indexOfFirst { it.id == id }
        if (idx >= 0) user[idx] = t else user.add(t)
        saveUserTemplates(context, user)
        return t
    }

    /** Delete a user template (built-ins can't be deleted) and any app assignments to it. */
    fun deleteTemplate(context: Context, id: String) {
        saveUserTemplates(context, userTemplates(context).filterNot { it.id == id })
        val assigns = assignments(context).filterValues { it != id }
        prefs(context).edit().putString(ASSIGN_PREF, RootProfilesCore.assignmentsToJson(assigns)).apply()
    }

    // ---- assignments --------------------------------------------------------

    /** pkg -> templateId, for showing which profile an app was last put on. */
    fun assignments(context: Context): Map<String, String> =
        RootProfilesCore.parseAssignments(prefs(context).getString(ASSIGN_PREF, "") ?: "")

    private fun setAssignment(context: Context, pkg: String, id: String) {
        val m = assignments(context).toMutableMap()
        m[pkg] = id
        prefs(context).edit().putString(ASSIGN_PREF, RootProfilesCore.assignmentsToJson(m)).apply()
    }

    // ---- reading current state & applying -----------------------------------

    /** Read one app's current engine state (policy, expiry, hidden, watched). */
    private suspend fun stateFor(
        context: Context,
        uid: Int,
        policies: Map<Int, Int>,
        expiries: Map<Int, Long>,
        hiddenPkgs: Set<String>,
        pkgs: List<String>,
    ): RootProfilesCore.AppState {
        val pol = policies[uid] ?: MagiskGrants.QUERY
        val until = expiries[uid] ?: 0L
        val hidden = pkgs.any { it in hiddenPkgs }
        // "watched" means at least an undecided row exists with notify on; the
        // policy map only tells us ALLOW/DENY/QUERY, so treat any non-QUERY (or a
        // present row) as already reachable. A QUERY app with no row is unwatched.
        val watched = pol != MagiskGrants.QUERY || uid in policies
        return RootProfilesCore.AppState(policy = pol, untilSec = until, hidden = hidden, watched = watched)
    }

    /**
     * Apply [template] to each (pkg, uid) in [targets]. Reads the current state
     * once, plans per app, and runs the actions. Returns how many apps were
     * changed. Magisk backend only.
     */
    suspend fun applyToApps(
        context: Context,
        template: RootProfilesCore.Template,
        targets: List<Pair<String, Int>>,
    ): Int = withContext(Dispatchers.IO) {
        if (targets.isEmpty()) return@withContext 0
        val policies = MagiskGrants.allPolicies()
        val expiries = MagiskGrants.grantExpiries()
        val hiddenPkgs = MagiskDenyList.packages()
        val now = System.currentTimeMillis() / 1000L
        val toWatch = ArrayList<Int>()
        var changed = 0

        for ((pkg, uid) in targets) {
            val cur = stateFor(context, uid, policies, expiries, hiddenPkgs, listOf(pkg))
            val actions = RootProfilesCore.plan(template, cur, now)
            if (actions.isEmpty()) {
                setAssignment(context, pkg, template.id)
                continue
            }
            var ok = true
            for (a in actions) {
                when (a) {
                    is RootProfilesCore.Action.SetPolicy ->
                        if (!MagiskGrants.setPolicy(uid, a.policy, a.untilSec)) ok = false
                    is RootProfilesCore.Action.Deny ->
                        if (a.add) {
                            if (!MagiskDenyList.add(context, pkg)) ok = false
                        } else {
                            if (!MagiskDenyList.remove(pkg)) ok = false
                        }
                    RootProfilesCore.Action.WatchOn -> toWatch.add(uid)
                }
            }
            if (ok) {
                setAssignment(context, pkg, template.id)
                changed++
            }
        }
        if (toWatch.isNotEmpty()) MagiskGrants.enableWatch(toWatch)
        changed
    }

    /**
     * Scan /proc for processes running in a su domain (`u:r:magisk:s0` /
     * `u:r:su:s0`) — i.e. root granted to an app and in use right now — and
     * report each with its SELinux context, effective capabilities, and the
     * owning app uid (nearest app-range ancestor). Read-only; nothing is changed.
     * Runs through the foreign-root lane, so it works on any Magisk root.
     */
    private val SCAN = """
        for d in /proc/[0-9]*; do
          s="${'$'}d/status"
          [ -r "${'$'}s" ] || continue
          ctx=${'$'}(cat "${'$'}d/attr/current" 2>/dev/null | tr -d '\000')
          case "${'$'}ctx" in
            u:r:magisk:s0|u:r:su:s0) ;;
            *) continue ;;
          esac
          eff=${'$'}(sed -n 's/^CapEff:[[:space:]]*//p' "${'$'}s")
          [ -n "${'$'}eff" ] || continue
          pid=${'$'}{d#/proc/}
          echo "PID ${'$'}pid"
          echo "CTX ${'$'}ctx"
          up=${'$'}pid; n=0
          while [ ${'$'}n -lt 6 ]; do
            us="/proc/${'$'}up/status"
            [ -r "${'$'}us" ] || break
            uid=${'$'}(sed -n 's/^Uid:[[:space:]]*\([0-9]*\).*/\1/p' "${'$'}us")
            if [ "${'$'}uid" -ge 10000 ] 2>/dev/null; then echo "APP ${'$'}uid"; break; fi
            ppid=${'$'}(sed -n 's/^PPid:[[:space:]]*//p' "${'$'}us")
            [ "${'$'}ppid" = "0" ] && break
            up=${'$'}ppid; n=${'$'}((n+1))
          done
          echo "CAP ${'$'}eff"
        done
    """.trimIndent()

    /** Live root sessions right now, newest attribution best-effort. Empty when none / no root. */
    suspend fun liveRootSessions(): List<CapabilityCore.Session> = withContext(Dispatchers.IO) {
        val r = ForeignRoot.execute(SCAN) ?: return@withContext emptyList()
        if (r.exitCode != 0) return@withContext emptyList()
        CapabilityCore.parseSessions(r.output)
    }
}

/**
 * CapabilityCore — decode the Linux capability mask and SELinux context of a
 * process, so Sovereign can SHOW what an app's live root session is actually
 * using. Read-only and pure (no Android), so it is unit-tested against sample
 * /proc text; [RootProfiles]'s inspector runs the root command that gathers it.
 *
 * Why read-only: the Magisk engine grants full uid 0 and cannot narrow an app's
 * capabilities, so there is nothing honest to toggle here — only to reveal.
 */
object CapabilityCore {

    /** Linux capability names, index = bit position. Current kernels define 0..40. */
    val NAMES: List<String> = listOf(
        "CHOWN", "DAC_OVERRIDE", "DAC_READ_SEARCH", "FOWNER", "FSETID",
        "KILL", "SETGID", "SETUID", "SETPCAP", "LINUX_IMMUTABLE",
        "NET_BIND_SERVICE", "NET_BROADCAST", "NET_ADMIN", "NET_RAW", "IPC_LOCK",
        "IPC_OWNER", "SYS_MODULE", "SYS_RAWIO", "SYS_CHROOT", "SYS_PTRACE",
        "SYS_PACCT", "SYS_ADMIN", "SYS_BOOT", "SYS_NICE", "SYS_RESOURCE",
        "SYS_TIME", "SYS_TTY_CONFIG", "MKNOD", "LEASE", "AUDIT_WRITE",
        "AUDIT_CONTROL", "SETFCAP", "MAC_OVERRIDE", "MAC_ADMIN", "SYSLOG",
        "WAKE_ALARM", "BLOCK_SUSPEND", "AUDIT_READ", "PERFMON", "BPF",
        "CHECKPOINT_RESTORE",
    )

    /** Every capability the kernel knows, as a bit mask. "Full root" is this set. */
    val FULL_MASK: Long = (0 until NAMES.size).fold(0L) { acc, b -> acc or (1L shl b) }

    /** Parse a hex mask (e.g. "000001ffffffffff", with or without 0x) to a Long. */
    fun parseMask(hex: String): Long? {
        val s = hex.trim().removePrefix("0x").removePrefix("0X")
        if (s.isEmpty() || s.length > 16) return null
        return try {
            java.math.BigInteger(s, 16).toLong()
        } catch (e: NumberFormatException) {
            null
        }
    }

    /** The capability names set in [mask], in bit order. Unknown bits -> "CAP_<n>". */
    fun names(mask: Long): List<String> {
        val out = ArrayList<String>()
        for (b in 0 until 64) {
            if (mask and (1L shl b) != 0L) out.add(if (b < NAMES.size) NAMES[b] else "CAP_$b")
        }
        return out
    }

    /** True when every known capability is held — i.e. unrestricted root. */
    fun isFullRoot(mask: Long): Boolean = (mask and FULL_MASK) == FULL_MASK

    /** Pull the "CapEff:" hex value out of /proc/<pid>/status text. */
    fun capEffFromStatus(statusText: String): String? =
        statusText.lineSequence()
            .firstOrNull { it.startsWith("CapEff:") }
            ?.substringAfter(':')?.trim()
            ?.takeIf { it.isNotEmpty() }

    /** Pull the "Uid:" real uid (first field) out of /proc/<pid>/status text. */
    fun uidFromStatus(statusText: String): Int? =
        statusText.lineSequence()
            .firstOrNull { it.startsWith("Uid:") }
            ?.substringAfter(':')?.trim()?.split(Regex("\\s+"))?.firstOrNull()
            ?.toIntOrNull()

    /**
     * One live root process in a su domain, as the inspector shows it.
     * [ownerUid] is the app uid the inspector attributed it to (the nearest
     * app-range ancestor), or null when it could not be resolved.
     */
    data class Session(
        val pid: Int,
        val context: String,
        val caps: List<String>,
        val fullRoot: Boolean,
        val ownerUid: Int? = null,
    )

    /** Android assigns normal apps uids at or above this. */
    const val APP_UID_MIN = 10000

    /**
     * Parse the inspector command's output. Each process is a block:
     *   PID <pid>
     *   CTX <selinux context>
     *   APP <owner app uid>     (optional; omitted when unresolved)
     *   CAP <capEff hex>        (closes the block)
     * Robust to extra/blank lines and missing optional lines; a process missing
     * its CAP line is skipped.
     */
    fun parseSessions(out: String): List<Session> {
        val sessions = ArrayList<Session>()
        var pid: Int? = null
        var ctx = ""
        var owner: Int? = null
        for (raw in out.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("PID ") -> { pid = line.removePrefix("PID ").trim().toIntOrNull(); ctx = ""; owner = null }
                line.startsWith("CTX ") -> ctx = line.removePrefix("CTX ").trim()
                line.startsWith("APP ") -> owner = line.removePrefix("APP ").trim().toIntOrNull()?.takeIf { it >= APP_UID_MIN }
                line.startsWith("CAP ") -> {
                    val p = pid ?: continue
                    val mask = parseMask(line.removePrefix("CAP ").trim()) ?: continue
                    sessions.add(Session(p, ctx, names(mask), isFullRoot(mask), owner))
                    pid = null; ctx = ""; owner = null
                }
            }
        }
        return sessions
    }
}

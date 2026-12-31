package com.sovereign.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Root Profiles: named presets of the per-app root settings the Magisk engine
 * enforces, put on many apps at once.
 *
 *   - grant:  ALLOW, DENY, or ASK (undecided and watched, so the next request prompts)
 *   - expiry: an ALLOW that magiskd stops honoring after N hours
 *   - hide:   the app goes on the DenyList. Only with DENY: an app on that list has
 *             su taken out of its view, so "allowed and hidden" would be no root.
 *
 * Not offered, because the engine can't do it: dropping capabilities or changing the
 * SELinux domain per app (its policies row has no such fields), and a request
 * notification for allowed apps (MagiskGrants.QUIET_ALLOWED: it froze the phone).
 *
 * [RootProfilesCore] is pure and unit-tested, [RootProfiles] does the reading and
 * writing. [CapabilityCore] is the read-only "who has root right now" list.
 */
object RootProfilesCore {

    /** How a profile wants an app's root request answered. */
    enum class Grant { ALLOW, DENY, ASK }

    /**
     * [id] is the stable key an app is assigned to. [expiryHours] counts only with ALLOW
     * (0 = forever), [hide] only with DENY. [builtIn] presets can't be edited or deleted.
     */
    data class Template(
        val id: String,
        val name: String,
        val grant: Grant,
        val expiryHours: Int = 0,
        val hide: Boolean = false,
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
    )

    /** One engine change [plan] asks for. [RootProfiles] turns each into a call. */
    sealed class Action {
        /** Write the app's policy row. [untilSec] 0 = forever. */
        data class SetPolicy(val policy: Int, val untilSec: Long) : Action()
        /** Add the app to the DenyList ([add] true) or remove it. */
        data class Deny(val add: Boolean) : Action()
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
        put("hide", t.hide)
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
            expiryHours = if (grant == Grant.ALLOW) o.optInt("expiryHours", 0).coerceAtLeast(0) else 0,
            hide = grant == Grant.DENY && o.optBoolean("hide", false),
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

    /** The shipped presets. The screen shows their names translated (see builtInName). */
    fun starterTemplates(): List<Template> = listOf(
        Template("trusted", "Root forever", Grant.ALLOW, builtIn = true),
        Template("session", "Root for one hour", Grant.ALLOW, expiryHours = 1, builtIn = true),
        Template("ask", "Ask me", Grant.ASK, builtIn = true),
        Template("locked", "No root, and hidden", Grant.DENY, hide = true, builtIn = true),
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

        val wantHidden = t.hide && t.grant == Grant.DENY
        if (wantHidden != cur.hidden) out.add(Action.Deny(add = wantHidden))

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
        hide: Boolean,
    ): RootProfilesCore.Template? {
        if (!RootProfilesCore.validName(name)) return null
        val user = userTemplates(context).toMutableList()
        val id = existingId?.takeIf { eid -> user.any { it.id == eid } }
            ?: RootProfilesCore.slug(name, (allTemplates(context).map { it.id }).toSet())
        val t = RootProfilesCore.Template(
            id = id, name = name.trim(), grant = grant,
            expiryHours = if (grant == RootProfilesCore.Grant.ALLOW) expiryHours.coerceAtLeast(0) else 0,
            hide = hide && grant == RootProfilesCore.Grant.DENY,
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

    /** What the engine holds right now, read in one go. */
    class Snapshot(
        private val policies: Map<Int, Int>,
        private val expiries: Map<Int, Long>,
        private val hidden: Set<String>,
        /** The DenyList is switched on. When off, nothing on it is hidden. */
        val hidingOn: Boolean,
    ) {
        fun state(pkg: String, uid: Int) = RootProfilesCore.AppState(
            policy = policies[uid] ?: MagiskGrants.QUERY,
            untilSec = expiries[uid] ?: 0L,
            hidden = pkg in hidden,
        )
    }

    /** Null when the Magisk engine doesn't answer. */
    suspend fun snapshot(): Snapshot? = withContext(Dispatchers.IO) {
        if (!MagiskGrants.isAvailable()) null
        else Snapshot(
            MagiskGrants.allPolicies(), MagiskGrants.grantExpiries(),
            MagiskDenyList.packages(), MagiskDenyList.isEnforced(),
        )
    }

    data class Outcome(val changed: Int, val already: Int, val failed: Set<String>, val hidingOff: Boolean)

    /** Put [template] on each (package, uid). */
    suspend fun applyToApps(
        context: Context,
        template: RootProfilesCore.Template,
        targets: List<Pair<String, Int>>,
    ): Outcome = withContext(Dispatchers.IO) {
        val snap = snapshot()
            ?: return@withContext Outcome(0, 0, targets.map { it.first }.toSet(), hidingOff = false)
        val now = System.currentTimeMillis() / 1000L
        var changed = 0
        var already = 0
        val failed = LinkedHashSet<String>()
        for ((pkg, uid) in targets) {
            val actions = RootProfilesCore.plan(template, snap.state(pkg, uid), now)
            var ok = actions.map { a ->
                when (a) {
                    // A blocked app stays quiet, as when the user says no in the prompt.
                    is RootProfilesCore.Action.SetPolicy ->
                        if (a.policy == MagiskGrants.DENY)
                            MagiskGrants.setPolicyFull(uid, a.policy, logging = false, notification = false)
                        else MagiskGrants.setPolicy(uid, a.policy, a.untilSec)
                    is RootProfilesCore.Action.Deny ->
                        if (a.add) MagiskDenyList.add(context, pkg) else MagiskDenyList.remove(pkg)
                }
            }.all { it }
            // The engine only asks about an app that is watched; a lapsed grant isn't.
            if (template.grant == RootProfilesCore.Grant.ASK && !MagiskGrants.enableWatch(listOf(uid))) ok = false
            if (!ok) { failed.add(pkg); continue }
            setAssignment(context, pkg, template.id)
            if (actions.isEmpty()) already++ else changed++
        }
        Outcome(changed, already, failed, hidingOff = template.hide && !snap.hidingOn)
    }

    /**
     * Root shells are started by magiskd, so their parent says nothing about the app.
     * But the app's own `su` hands its input and output over, so both hold the same pipes.
     * R lines are root processes, U lines the apps' `su`. The scan leaves itself out.
     */
    internal val SCAN = """
        me=${'$'}${'$'}
        links() { for n in 0 1 2; do readlink "/proc/${'$'}1/fd/${'$'}n" 2>/dev/null; done | tr '\n' ' '; }
        ps -A -o PID=,PPID=,UID=,LABEL=,CMD=,NAME= | while read -r pid ppid uid label cmd name; do
          case "${'$'}label" in
            u:r:magisk:s0|u:r:su:s0)
              [ "${'$'}pid" = "${'$'}me" ] && continue
              [ "${'$'}ppid" = "${'$'}me" ] && continue
              [ "${'$'}cmd" = magiskd ] && continue
              name=${'$'}{name%% *}; name=${'$'}{name##*/}
              cap=
              while read -r k v; do [ "${'$'}k" = CapEff: ] && cap=${'$'}v; done 2>/dev/null < "/proc/${'$'}pid/status"
              [ -n "${'$'}cap" ] && echo "R ${'$'}pid ${'$'}ppid ${'$'}label ${'$'}cap ${'$'}{name:-${'$'}cmd} ${'$'}(links ${'$'}pid)" ;;
            *)
              [ "${'$'}cmd" = su ] && [ "${'$'}uid" -ge 10000 ] && echo "U ${'$'}uid ${'$'}(links ${'$'}pid)" ;;
          esac
        done
        echo END
    """.trimIndent()

    /** Who has root right now. Null when that couldn't be read. */
    suspend fun liveRootSessions(): List<CapabilityCore.Session>? = withContext(Dispatchers.IO) {
        val out = ForeignRoot.execute(SCAN)?.output ?: return@withContext null
        if (out.lineSequence().none { it.trim() == "END" }) null else CapabilityCore.parseSessions(out)
    }
}

/**
 * CapabilityCore — decode the Linux capability mask and SELinux context of a
 * process, so Sovereign can SHOW what an app's live root session is actually
 * using. Read-only and pure (no Android), so it is unit-tested against sample
 * scan output; [RootProfiles.liveRootSessions] runs the root command that gathers it.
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

    /** One live root process. [ownerUid] is the app that started it, null when unknown. */
    data class Session(
        val pid: Int,
        val name: String,
        val context: String,
        val caps: List<String>,
        val fullRoot: Boolean,
        val ownerUid: Int? = null,
    )

    /** Only these belong to one app and its shell; /dev/null and terminals are shared. */
    private fun pipes(links: List<String>) = links.filter { it.startsWith("pipe:[") || it.startsWith("socket:[") }

    /** Reads what RootProfiles.SCAN prints. A child without own pipes gets its parent's app. */
    fun parseSessions(out: String): List<Session> {
        val lines = out.lineSequence().map { it.trim().split(Regex("\\s+")) }.toList()
        val appOf = HashMap<String, Int>()
        lines.filter { it[0] == "U" && it.size > 2 }.forEach { f ->
            f[1].toIntOrNull()?.let { uid -> pipes(f.drop(2)).forEach { appOf[it] = uid } }
        }
        val roots = lines.filter { it[0] == "R" && it.size >= 6 }
        val parent = roots.associate { it[1] to it[2] }
        val direct = roots.associate { f -> f[1] to pipes(f.drop(6)).firstNotNullOfOrNull { appOf[it] } }
        return roots.mapNotNull { f ->
            val pid = f[1].toIntOrNull() ?: return@mapNotNull null
            val mask = parseMask(f[4]) ?: return@mapNotNull null
            val owner = generateSequence(f[1]) { parent[it] }.take(10).firstNotNullOfOrNull { direct[it] }
            Session(pid, f[5], f[3], names(mask), isFullRoot(mask), owner)
        }
    }
}

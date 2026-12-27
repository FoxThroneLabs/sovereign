package com.sovereign.app

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * MagiskGrants — Tier 2 of the Throne backend.
 *
 * When Sovereign's own daemon (sovereignd) is not the ruler but the phone is
 * rooted by the forked Magisk engine, the superuser grant list lives in
 * Magisk's own policy database: /data/adb/magisk.db, table `policies`
 * (uid, policy, until, logging, notification). This reads and edits it through
 * the foreign-root lane — ForeignRoot -> `su -c "magisk --sqlite ..."` — exactly
 * the way the upstream Magisk app's MagiskDB does.
 *
 * The foreign-root detector/lane stays the single root path; this only layers
 * the policy queries on top of it, so nothing about foreign-root detection
 * changes.
 *
 * Facts that shape this (from Magisk source):
 *   - magiskd reads the policies table per su request (core/su/db.rs), so edits
 *     made here take effect on the very next request — no daemon reload needed.
 *   - SuPolicy ints: Query=0, Deny=1, Allow=2, Restrict=3. An "active grant" is
 *     a row with policy=Allow.
 *   - The manager (com.sovereign.app) is auto-allowed silently and is NOT stored
 *     in `policies`, so Sovereign itself never shows up in the list — expected.
 *   - magisk.db has no persistent su-request log, so request history is not
 *     available from this backend (grantHistory() is empty here).
 */
object MagiskGrants {
    private const val TAG = "MagiskGrants"
    const val ALLOW = 2
    const val DENY = 1
    const val QUERY = 0

    /** The adb shell's uid. A policy row for it is "root for ADB" (Magisk v31 has
     *  no separate apps/ADB access setting; shell is just another uid). */
    const val SHELL_UID = 2000

    /** SQL fragment: a row whose expiry has passed. magiskd ignores such rows. */
    private const val EXPIRED = "until>0 AND until<=strftime('%s','now')"

    /**
     * Allowed apps are quiet. With log/notify on, magiskd starts a `content call` to
     * SovereignMagiskProvider for EVERY su request, and we ignore it for an allowed app
     * (SuAccess.onEngineCallback). When Sovereign isn't running, each of those holds one
     * of system_server's 32 binder threads until our process is up; an app that uses root
     * a lot can take them all, and then no app can start and the phone freezes.
     */
    internal const val QUIET_ALLOWED =
        "UPDATE policies SET logging=0,notification=0 WHERE policy=$ALLOW AND (logging<>0 OR notification<>0)"

    /** One policy row. Only an app that isn't allowed has anything to tell us. */
    internal fun policyRow(uid: Int, policy: Int, untilSec: Long = 0L): String {
        val tell = if (policy == ALLOW) 0 else 1
        return "REPLACE INTO policies (uid,policy,until,logging,notification) " +
            "VALUES ($uid,$policy,${untilSec.coerceAtLeast(0L)},$tell,$tell)"
    }

    private fun nowSec(): Long = System.currentTimeMillis() / 1000L

    /**
     * Run one SQL statement against magisk.db via `magisk --sqlite`, as root
     * through the foreign lane. Returns the raw output (rows printed as
     * `col=val|col=val`), or null when no foreign su answered or the query
     * failed. (ForeignRoot.execute puts the engine's bin dir on PATH, so a bare
     * `magisk` resolves even when the forked engine doesn't export it itself.)
     */
    private suspend fun sqlite(sql: String): String? {
        val safe = sql.replace("\"", "\\\"")
        val r = ForeignRoot.execute("magisk --sqlite \"$safe\"") ?: return null
        if (r.exitCode != 0) {
            Log.e(TAG, "sqlite exit ${r.exitCode}")
            return null
        }
        return r.output
    }

    /** True when the Magisk engine answers a policy-db query (rooted + magisk present). */
    suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        sqlite("SELECT count(*) AS n FROM policies") != null
    }

    /** Parse `magisk --sqlite` output: one row per line, cells split on '|', `key=value`. */
    private fun parseRows(out: String): List<Map<String, String>> =
        out.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                line.split("|").mapNotNull { cell ->
                    val i = cell.indexOf('=')
                    if (i <= 0) null else cell.substring(0, i).trim() to cell.substring(i + 1).trim()
                }.toMap()
            }
            .filter { it.isNotEmpty() }
            .toList()

    /**
     * Active grants = policy=Allow rows. Package name(s) are resolved from the
     * uid via PackageManager (Magisk dropped the stored package_name column).
     * Magisk keeps no granted-at / use-count, so those come back as 0; callers
     * render them gracefully.
     */
    suspend fun listGrants(context: Context): List<SovereignSu.Grant> = withContext(Dispatchers.IO) {
        val out = sqlite(
            "SELECT uid, policy, until FROM policies WHERE policy=$ALLOW " +
                "AND (until=0 OR until>strftime('%s','now'))"
        ) ?: return@withContext emptyList()
        val pm = context.packageManager
        parseRows(out).mapNotNull { cells ->
            val uid = cells["uid"]?.toIntOrNull() ?: return@mapNotNull null
            val pkgs = try {
                pm.getPackagesForUid(uid)?.toList() ?: emptyList()
            } catch (e: Exception) {
                emptyList()
            }
            SovereignSu.Grant(uid = uid, packages = pkgs, grantedAt = 0L, lastUsed = 0L, uses = 0)
        }
    }

    /** Magisk keeps no persistent request log in magisk.db, so history is empty here. */
    suspend fun grantHistory(): List<SovereignSu.GrantEvent> = emptyList()

    /** Revoke = drop the uid's policy row; the next su request re-prompts. */
    suspend fun revokeGrant(uid: Int): Boolean = withContext(Dispatchers.IO) {
        val r = ForeignRoot.execute("magisk --sqlite \"DELETE FROM policies WHERE uid=$uid\"")
        r != null && r.exitCode == 0
    }

    /**
     * Every policy row as uid -> policy int (Allow=2, Deny=1, …), both allow and
     * deny. Backs the app-list screen, where a per-app toggle reflects whether
     * that app's uid currently holds an Allow row. An Allow whose expiry has
     * passed is reported as QUERY: magiskd no longer honors it, so it is not a grant.
     */
    suspend fun allPolicies(): Map<Int, Int> = withContext(Dispatchers.IO) {
        val out = sqlite("SELECT uid, policy, until FROM policies") ?: return@withContext emptyMap()
        val now = nowSec()
        parseRows(out).mapNotNull { cells ->
            val uid = cells["uid"]?.toIntOrNull() ?: return@mapNotNull null
            val pol = cells["policy"]?.toIntOrNull() ?: return@mapNotNull null
            val until = cells["until"]?.toLongOrNull() ?: 0L
            uid to (if (pol == ALLOW && until in 1..now) QUERY else pol)
        }.toMap()
    }

    /** uid -> expiry (epoch seconds) for every still-active TIMED grant. Forever
     *  grants (until=0) are not listed. */
    suspend fun grantExpiries(): Map<Int, Long> = withContext(Dispatchers.IO) {
        val out = sqlite(
            "SELECT uid, until FROM policies WHERE policy=$ALLOW AND until>strftime('%s','now')"
        ) ?: return@withContext emptyMap()
        parseRows(out).mapNotNull { cells ->
            val uid = cells["uid"]?.toIntOrNull() ?: return@mapNotNull null
            val until = cells["until"]?.toLongOrNull() ?: return@mapNotNull null
            uid to until
        }.toMap()
    }

    /**
     * Set a uid's policy to [policy] (ALLOW grants, DENY blocks). REPLACE keeps
     * exactly one row per uid, like Magisk's own MagiskDB.setPolicy, but quiet for
     * an allowed app ([QUIET_ALLOWED]). [untilSec] is the expiry in epoch
     * seconds; 0 (the default) means forever. magiskd reads this on the uid's
     * next su request, so a pre-grant here means that app is allowed without a
     * live prompt (which is what the Magisk engine still lacks).
     */
    suspend fun setPolicy(uid: Int, policy: Int, untilSec: Long = 0L): Boolean = withContext(Dispatchers.IO) {
        val r = ForeignRoot.execute("magisk --sqlite \"${policyRow(uid, policy, untilSec)}\"")
        r != null && r.exitCode == 0
    }

    /**
     * Write a uid's full policy row, choosing the logging/notification flags.
     * Used when denying (flags off, so the engine stops calling us about that
     * app).
     */
    suspend fun setPolicyFull(
        uid: Int,
        policy: Int,
        logging: Boolean,
        notification: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val sql = "REPLACE INTO policies (uid,policy,until,logging,notification) " +
            "VALUES ($uid,$policy,0,${if (logging) 1 else 0},${if (notification) 1 else 0})"
        val r = ForeignRoot.execute("magisk --sqlite \"$sql\"")
        r != null && r.exitCode == 0
    }

    /**
     * Turn on magiskd's notify callback for [uids] WITHOUT changing any existing
     * grant. magiskd only calls Sovereign's provider for a uid whose policy row
     * has logging or notification on (native su/connect.rs notify_app guard), so
     * this is what makes a first-time su request from a watched app reach
     * SovereignMagiskProvider — even though the engine itself still denies it
     * (v31.1 has no live prompt; it grants only a stored Allow).
     *
     *   - a uid with no row      -> insert QUERY (still denied) with log+notify on
     *   - a uid whose policy != ALLOW -> keep the policy, turn log+notify on
     *   - an ALLOW row           -> grant untouched, log+notify off ([QUIET_ALLOWED])
     *
     * Statements are batched into a few `magisk --sqlite` calls. Returns true
     * only if every batch ran (or there was nothing to do).
     */
    suspend fun enableWatch(uids: List<Int>): Boolean = withContext(Dispatchers.IO) {
        // A timed grant that ran out is ignored by magiskd entirely, notify flags
        // included, so that app would be denied with no prompt. Turn every expired
        // row back into an undecided, watched one (forever, log+notify on). Then quiet
        // the allowed ones, which older versions left on.
        ForeignRoot.execute(
            "magisk --sqlite \"UPDATE policies SET policy=$QUERY,until=0,logging=1,notification=1 WHERE $EXPIRED; $QUIET_ALLOWED\""
        )
        if (uids.isEmpty()) return@withContext true
        val existing = allPolicies()
        val stmts = ArrayList<String>()
        for (uid in uids.distinct()) {
            when (existing[uid]) {
                null -> stmts.add(
                    "INSERT INTO policies (uid,policy,until,logging,notification) " +
                        "VALUES ($uid,$QUERY,0,1,1)"
                )
                ALLOW -> { /* already granted, and quiet */ }
                else -> stmts.add("UPDATE policies SET logging=1,notification=1 WHERE uid=$uid")
            }
        }
        if (stmts.isEmpty()) return@withContext true
        var ok = true
        stmts.chunked(40).forEach { chunk ->
            val sql = chunk.joinToString("; ")
            val r = ForeignRoot.execute("magisk --sqlite \"$sql\"")
            if (r == null || r.exitCode != 0) ok = false
        }
        ok
    }
}

/**
 * GrantSource — one front door for the Throne UI over both backends.
 *
 * Prefers Sovereign's own daemon (richer: real request history, granted-at,
 * use counts). Falls back to the Magisk engine's policy db (via MagiskGrants,
 * which runs through the foreign-root lane) when the daemon isn't the ruler.
 * Resolve the backend once per refresh, then pass it to the other calls so a
 * single screen never mixes the two.
 */
object GrantSource {
    /** KERNEL = Sovereign's kernel-patch method: grants are KernelPatch's in-kernel
     *  su allowlist (KernelRoot), not a policy db. No expiry, no DenyList there. */
    enum class Backend { NONE, DAEMON, MAGISK, KERNEL }

    private fun kernelCtx(): Context? = KernelRoot.context()?.takeIf { KernelRoot.isActive(it) }

    suspend fun backend(): Backend = withContext(Dispatchers.IO) {
        val ping = SovereignSu.ping()
        when {
            ping != null && !ping.startsWith("err ") -> Backend.DAEMON
            MagiskGrants.isAvailable() -> Backend.MAGISK
            kernelCtx() != null -> Backend.KERNEL
            else -> Backend.NONE
        }
    }

    suspend fun listGrants(context: Context, backend: Backend): List<SovereignSu.Grant> =
        when (backend) {
            Backend.DAEMON -> withContext(Dispatchers.IO) { SovereignSu.listGrants() }
            Backend.MAGISK -> MagiskGrants.listGrants(context)
            Backend.KERNEL -> KernelRoot.grantedUids(context).map { uid ->
                val pkgs = try {
                    context.packageManager.getPackagesForUid(uid)?.toList() ?: emptyList()
                } catch (e: Exception) { emptyList() }
                SovereignSu.Grant(uid = uid, packages = pkgs, grantedAt = 0L, lastUsed = 0L, uses = 0)
            }
            Backend.NONE -> emptyList()
        }

    suspend fun grantHistory(backend: Backend): List<SovereignSu.GrantEvent> =
        when (backend) {
            Backend.DAEMON -> withContext(Dispatchers.IO) { SovereignSu.grantHistory() }
            else -> emptyList()
        }

    suspend fun revoke(uid: Int, backend: Backend): Boolean =
        when (backend) {
            Backend.DAEMON -> withContext(Dispatchers.IO) { SovereignSu.revokeGrant(uid) }
            Backend.MAGISK -> MagiskGrants.revokeGrant(uid)
            Backend.KERNEL -> withContext(Dispatchers.IO) { kernelCtx() }?.let { KernelRoot.revoke(it, uid) } ?: false
            Backend.NONE -> false
        }

    /**
     * The app-list screen's read + write. Proactive grant/deny lands in the
     * Magisk engine's policy db; the daemon backend grants only through its live
     * prompt, so there it reports no map and refuses the write (the UI gates the
     * app list to the Magisk backend).
     */
    suspend fun allPolicies(backend: Backend): Map<Int, Int> =
        when (backend) {
            Backend.MAGISK -> MagiskGrants.allPolicies()
            Backend.KERNEL -> withContext(Dispatchers.IO) { kernelCtx() }?.let { ctx ->
                KernelRoot.grantedUids(ctx).associateWith { MagiskGrants.ALLOW }
            } ?: emptyMap()
            else -> emptyMap()
        }

    /** [untilSec]: expiry in epoch seconds, 0 = forever (the default). Expiry is a
     *  Magisk-engine feature; the kernel allowlist has none (forever or off). */
    suspend fun setPolicy(uid: Int, policy: Int, backend: Backend, untilSec: Long = 0L): Boolean =
        when (backend) {
            Backend.MAGISK -> MagiskGrants.setPolicy(uid, policy, untilSec)
            Backend.KERNEL -> withContext(Dispatchers.IO) { kernelCtx() }?.let { ctx ->
                if (untilSec != 0L) false
                else if (policy == MagiskGrants.ALLOW) KernelRoot.grant(ctx, uid)
                else KernelRoot.revoke(ctx, uid)
            } ?: false
            else -> false
        }

    /** uid -> expiry (epoch seconds) for active timed grants; forever grants are absent. */
    suspend fun grantExpiries(backend: Backend): Map<Int, Long> =
        when (backend) {
            Backend.MAGISK -> MagiskGrants.grantExpiries()
            else -> emptyMap()
        }
}

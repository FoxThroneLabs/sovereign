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
    private const val ALLOW = 2

    /**
     * Run one SQL statement against magisk.db via `magisk --sqlite`, as root
     * through the foreign lane. Returns the raw output (rows printed as
     * `col=val|col=val`), or null when no foreign su answered or the query
     * failed.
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
        val out = sqlite("SELECT uid, policy, until FROM policies WHERE policy=$ALLOW")
            ?: return@withContext emptyList()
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
    enum class Backend { NONE, DAEMON, MAGISK }

    suspend fun backend(): Backend = withContext(Dispatchers.IO) {
        val ping = SovereignSu.ping()
        when {
            ping != null && !ping.startsWith("err ") -> Backend.DAEMON
            MagiskGrants.isAvailable() -> Backend.MAGISK
            else -> Backend.NONE
        }
    }

    suspend fun listGrants(context: Context, backend: Backend): List<SovereignSu.Grant> =
        when (backend) {
            Backend.DAEMON -> withContext(Dispatchers.IO) { SovereignSu.listGrants() }
            Backend.MAGISK -> MagiskGrants.listGrants(context)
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
            Backend.NONE -> false
        }
}

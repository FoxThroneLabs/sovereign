package com.sovereign.app

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * SovereignSu — the app's client for Sovereign's own root daemon.
 *
 * Written by Anon. This is the app half of Phase 3 step 4 (graduation):
 * the app stops shelling out to a foreign `su` and instead asks
 * sovereignd — over its abstract socket, through the HMAC token
 * handshake — to run commands as root.
 *
 * WIRE PROTOCOL (mirrors sovereignd src/main.rs exactly; the same
 * protocol the sushim client speaks):
 *   frames are 4-byte big-endian length + payload.
 *   1. daemon -> client: "nonce <hex>"        (or "err root-or-shell-only")
 *   2. client -> daemon: "auth <hex>"         HMAC-SHA256(token, nonce)
 *   3. client -> daemon: "ping"  |  "exec <json>"
 *      exec json: {"argv":["/system/bin/sh","-c","..."], "cwd":"...", "env":{...}}
 *   4. exec only: client -> daemon: exactly ONE stdin frame (raw bytes)
 *   5. daemon -> client: "out <base64>" / "err <base64>" chunks, then
 *      exactly one terminal frame: "exit <code>" | "exit signal <n>" |
 *      "exit timeout". Failures arrive as one "err <word>" frame
 *      (auth-failed, forbidden, exec-bad-request, exec-spawn-failed,
 *      degraded-mode).
 *
 * REQUIREMENTS
 *   - The daemon must carry the app door (attempt 26 / daemon v0.5.3+):
 *     the peer uid of com.sovereign.app is admitted to the same
 *     two-verb world as shell (ping + exec only). Against an older
 *     daemon every call honestly returns daemonError
 *     "root-or-shell-only" — surface it, never swallow it.
 *   - The token is read from /vendor/etc/sovereign/token (mode 0444).
 *     It is used only as the HMAC key. Never log it, never print it,
 *     never send it over the wire (the handshake sends only the MAC).
 *
 * v4 (2026-10-26, after the attempt-27 diagnosis): openAuthedSocket
 * now CONNECTS FIRST and reads the token only after the nonce has
 * arrived. The order matters for evidence: the daemon logs every
 * app-uid connection on its side, so a knock that dies at the token
 * read still leaves a witness line in daemon.log, instead of failing
 * in total silence the way the token-first order did. Failures are
 * also mirrored to logcat under the tag "SovereignSu" (the error
 * word only — never the token, never the MAC) so
 * `adb logcat -s SovereignSu` names a failure in one line.
 *
 * COPILOT WIRING CHECKLIST (nothing else may change):
 *   1. Save this file as app/src/main/java/com/sovereign/app/SovereignSu.kt
 *   2. In RootShell: keep its public API exactly as-is; replace only the
 *      internals of its command execution so commands run through
 *      SovereignSu.execShell(...) and its root check through
 *      SovereignSu.isRoot(). Paste back the changed RootShell functions
 *      before Keep All.
 *   3. Every function here BLOCKS. Callers must already be off the main
 *      thread (the old su calls had the same rule).
 *   4. Do not add a fallback to ProcessBuilder("su", ...). If the
 *      daemon is unreachable the honest answer is "not rooted".
 */
object SovereignSu {

    private const val SOCKET_NAME = "sovereignd"
    private val TOKEN_PATHS = listOf(
        "/dev/sovereign/token",
        "/vendor/etc/sovereign/token"
    )
    private const val HANDSHAKE_TIMEOUT_MS = 10_000
    private const val EXEC_READ_TIMEOUT_MS = 130_000
    private const val MAX_STDIN_BYTES = 1024 * 1024
    private const val MAX_CMD_BYTES = 60_000
    private const val TAG = "SovereignSu"

    /**
     * Which root backend handles exec / module / availability.
     *
     * MAGISK ships ACTIVE: the user installs Magisk separately and Sovereign
     * runs root through Magisk's own `su`. This is a temporary bridge while
     * our own root (SOVEREIGN_DAEMON) is brought to stable, Magisk-level
     * reliability. We bundle NO Magisk binary and copy NO Magisk source —
     * only the integration code that calls the `su` the user already has.
     * SOVEREIGN_DAEMON is our original root, kept wired up behind the scenes
     * and selectable for testing, but not the shipped default yet.
     */
    enum class RootMethod { MAGISK, SOVEREIGN_DAEMON }

    @Volatile
    var rootMethod: RootMethod = RootMethod.MAGISK

    private val DAEMON_ERRORS = setOf(
        "err root-or-shell-only",
        "err auth-failed",
        "err forbidden",
        "err exec-bad-request",
        "err exec-spawn-failed",
        "err degraded-mode"
    )

    /** Outcome of one daemon exec. exitCode is null on signal/timeout/error. */
    data class Result(
        val exitCode: Int?,
        val signal: Int?,
        val timedOut: Boolean,
        val stdout: ByteArray,
        val stderr: ByteArray,
        val daemonError: String?
    ) {
        val stdoutText: String get() = stdout.toString(Charsets.UTF_8)
        val stderrText: String get() = stderr.toString(Charsets.UTF_8)
        val ok: Boolean get() = daemonError == null && exitCode == 0
    }

    private fun failure(daemonError: String): Result {
        Log.e(TAG, "exec failed: $daemonError")
        return Result(null, null, false, ByteArray(0), ByteArray(0), daemonError)
    }

    /**
     * Proof of life for the ACTIVE root backend. Non-null means root works:
     * for Magisk, that `su` returns uid 0; for our daemon, its `ping` reply.
     */
    fun ping(): String? {
        return when (rootMethod) {
            RootMethod.MAGISK ->
                magiskExec(listOf("id", "-u"), ByteArray(0), null, null)
                    .takeIf { it.exitCode == 0 && it.stdoutText.trim() == "0" }
                    ?.let { "ok magisk-root" }
            RootMethod.SOVEREIGN_DAEMON -> daemonCommand("ping")
        }
    }

    /** Sends a non-exec command to the daemon and returns the single response frame. */
    fun daemonCommand(command: String): String? {
        return try {
            openAuthedSocket().use { socket ->
                val out = socket.outputStream
                val input = DataInputStream(socket.inputStream)
                writeFrame(out, command.toByteArray(Charsets.UTF_8))
                readFrame(input)?.toString(Charsets.UTF_8)
            }
        } catch (e: Exception) {
            Log.e(TAG, "daemonCommand '$command' failed: ${e.message ?: e.javaClass.simpleName}")
            null
        }
    }

    data class PendingGrant(
        val id: Long,
        val uid: Int,
        val packages: List<String>,
        val argv: List<String>,
        val cwd: String,
        val ageSecs: Long
    )

    fun pendingGrants(): List<PendingGrant> {
        val resp = daemonCommand("grant-pending") ?: return emptyList()
        if (!resp.startsWith("ok ")) return emptyList()
        val jsonStr = resp.removePrefix("ok ").trim()
        val list = mutableListOf<PendingGrant>()
        try {
            val array = JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val id = obj.getLong("id")
                val uid = obj.getInt("uid")
                
                val pkgsArr = obj.getJSONArray("packages")
                val pkgs = List(pkgsArr.length()) { pkgsArr.getString(it) }
                
                val argvArr = obj.getJSONArray("argv")
                val argv = List(argvArr.length()) { argvArr.getString(it) }
                
                val cwd = obj.optString("cwd", "")
                val ageSecs = obj.getLong("age_secs")
                
                list.add(PendingGrant(id, uid, pkgs, argv, cwd, ageSecs))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse pendingGrants: ${e.message}")
        }
        return list
    }

    fun sendVerdict(id: Long, verdict: String): Boolean {
        val resp = daemonCommand("grant-verdict $id $verdict")
        return resp?.startsWith("ok") == true
    }

    data class Grant(
        val uid: Int,
        val packages: List<String>,
        val grantedAt: Long,
        val lastUsed: Long,
        val uses: Int
    )

    fun listGrants(): List<Grant> {
        val resp = daemonCommand("grants-list") ?: return emptyList()
        if (!resp.startsWith("ok ")) return emptyList()
        val jsonStr = resp.removePrefix("ok ").trim()
        val list = mutableListOf<Grant>()
        try {
            val array = JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val uid = obj.getInt("uid")
                
                val pkgsArr = obj.getJSONArray("packages")
                val pkgs = List(pkgsArr.length()) { pkgsArr.getString(it) }
                
                val grantedAt = obj.getLong("granted_at")
                val lastUsed = obj.getLong("last_used")
                val uses = obj.getInt("uses")
                
                list.add(Grant(uid, pkgs, grantedAt, lastUsed, uses))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse listGrants: ${e.message}")
        }
        return list
    }

    fun revokeGrant(uid: Int): Boolean {
        val resp = daemonCommand("grants-revoke $uid")
        return resp?.startsWith("ok") == true
    }

    data class GrantEvent(
        val ts: Long,
        val uid: Int,
        val packageName: String,
        val argv: List<String>,
        val verdict: String
    )

    fun grantHistory(): List<GrantEvent> {
        val resp = daemonCommand("grants-history") ?: return emptyList()
        if (!resp.startsWith("ok ")) return emptyList()
        val jsonStr = resp.removePrefix("ok ").trim()
        val list = mutableListOf<GrantEvent>()
        try {
            val array = JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val ts = obj.getLong("ts")
                val uid = obj.getInt("uid")
                val packageName = obj.getString("package")
                
                val argvArr = obj.getJSONArray("argv")
                val argv = List(argvArr.length()) { argvArr.getString(it) }
                
                val verdict = obj.getString("verdict")
                
                list.add(GrantEvent(ts, uid, packageName, argv, verdict))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse grantHistory: ${e.message}")
        }
        return list
    }

    /** True only when the daemon itself proves root: `id` answers uid=0. */
    fun isRoot(): Boolean {
        val r = execShell("id")
        return r.daemonError == null && r.stdoutText.contains("uid=0(root)")
    }

    /** Run a shell command string as root: argv = /system/bin/sh -c <command>. */
    fun execShell(command: String, stdin: ByteArray = ByteArray(0)): Result =
        exec(listOf("/system/bin/sh", "-c", command), stdin)

    /**
     * Run an argv as root through the ACTIVE root backend (see [rootMethod]).
     * Validation is shared; execution routes to Magisk or our own daemon.
     */
    fun exec(
        argv: List<String>,
        stdin: ByteArray = ByteArray(0),
        cwd: String? = null,
        env: Map<String, String>? = null
    ): Result {
        if (argv.isEmpty() || argv[0].isEmpty()) return failure("bad-argv")
        if (stdin.size > MAX_STDIN_BYTES) return failure("stdin-too-large")
        return when (rootMethod) {
            RootMethod.MAGISK -> magiskExec(argv, stdin, cwd, env)
            RootMethod.SOVEREIGN_DAEMON -> daemonExec(argv, stdin, cwd, env)
        }
    }

    /** Our own root: run the argv as root through sovereignd's exec verb. */
    private fun daemonExec(
        argv: List<String>,
        stdin: ByteArray = ByteArray(0),
        cwd: String? = null,
        env: Map<String, String>? = null
    ): Result {
        val json = JSONObject()
        json.put("argv", JSONArray(argv))
        if (cwd != null) json.put("cwd", cwd)
        if (env != null) {
            val envJson = JSONObject()
            for ((k, v) in env) envJson.put(k, v)
            json.put("env", envJson)
        }
        val cmdPayload = "exec $json"
        if (cmdPayload.toByteArray(Charsets.UTF_8).size > MAX_CMD_BYTES) {
            return failure("command-too-large")
        }

        return try {
            openAuthedSocket().use { socket ->
                val out = socket.outputStream
                val input = DataInputStream(socket.inputStream)
                writeFrame(out, cmdPayload.toByteArray(Charsets.UTF_8))
                // The daemon reads exactly one stdin frame before it
                // parses the request — always send it, even empty.
                writeFrame(out, stdin)
                socket.soTimeout = EXEC_READ_TIMEOUT_MS

                val stdoutBuf = mutableListOf<ByteArray>()
                val stderrBuf = mutableListOf<ByteArray>()
                while (true) {
                    val frame = readFrame(input) ?: return failure("connection-closed")
                    val text = frame.toString(Charsets.UTF_8)
                    when {
                        text in DAEMON_ERRORS -> return failure(text.removePrefix("err "))
                        text.startsWith("out ") ->
                            stdoutBuf.add(Base64.decode(text.substring(4), Base64.NO_WRAP))
                        text.startsWith("err ") ->
                            stderrBuf.add(Base64.decode(text.substring(4), Base64.NO_WRAP))
                        text.startsWith("exit ") -> {
                            val rest = text.substring(5).trim()
                            return when {
                                rest == "timeout" -> Result(
                                    null, null, true,
                                    concat(stdoutBuf), concat(stderrBuf), null
                                )
                                rest.startsWith("signal ") -> Result(
                                    null, rest.substring(7).trim().toIntOrNull(), false,
                                    concat(stdoutBuf), concat(stderrBuf), null
                                )
                                else -> Result(
                                    rest.toIntOrNull(), null, false,
                                    concat(stdoutBuf), concat(stderrBuf), null
                                )
                            }
                        }
                        else -> return failure("protocol-error")
                    }
                }
                // The loop above only ever exits via return; this tail
                // exists so the use-lambda has a Result type and the
                // try expression type-checks on every Kotlin version.
                failure("connection-closed")
            }
        } catch (e: Exception) {
            failure("io: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // --- Magisk backend (shipped default, active) ---------------------------
    // Sovereign runs root through Magisk's `su` — the one the user installed
    // separately — until our own daemon root is stable. INTEGRATION ONLY: no
    // Magisk binary is bundled and no Magisk source is copied; we invoke the
    // `su` already on the device. See the root-method disclosure in README.
    private const val MAGISK_TIMEOUT_MS = 130_000L

    private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private fun magiskExec(
        argv: List<String>,
        stdin: ByteArray,
        cwd: String?,
        env: Map<String, String>?
    ): Result {
        val sb = StringBuilder()
        if (cwd != null) sb.append("cd ").append(shellQuote(cwd)).append(" && ")
        if (env != null && env.isNotEmpty()) {
            sb.append("env ")
            for ((k, v) in env) sb.append(k).append('=').append(shellQuote(v)).append(' ')
        }
        sb.append(argv.joinToString(" ") { shellQuote(it) })

        val proc = try {
            ProcessBuilder("su", "-c", sb.toString()).start()
        } catch (e: IOException) {
            // No `su` on PATH -> no Magisk/root present. Same contract as a
            // dead daemon so RootShell's Foxlink (shell-tier) fallback runs.
            return failure("no-root")
        }
        return try {
            val outBuf = java.io.ByteArrayOutputStream()
            val errBuf = java.io.ByteArrayOutputStream()
            val tOut = Thread { try { proc.inputStream.copyTo(outBuf) } catch (_: Exception) {} }
            val tErr = Thread { try { proc.errorStream.copyTo(errBuf) } catch (_: Exception) {} }
            tOut.start(); tErr.start()
            if (stdin.isNotEmpty()) {
                try { proc.outputStream.write(stdin) } catch (_: Exception) {}
            }
            try { proc.outputStream.close() } catch (_: Exception) {}

            val finished = proc.waitFor(
                MAGISK_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS
            )
            if (!finished) {
                proc.destroyForcibly()
                tOut.join(1000); tErr.join(1000)
                return Result(null, null, true, outBuf.toByteArray(), errBuf.toByteArray(), null)
            }
            tOut.join(2000); tErr.join(2000)
            // Magisk's su exits 1/127 when the user DENIES or su is missing;
            // surfaced as a normal nonzero exit so callers see the failure.
            Result(proc.exitValue(), null, false, outBuf.toByteArray(), errBuf.toByteArray(), null)
        } catch (e: Exception) {
            failure("magisk-io: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * Connect to @sovereignd and complete the token handshake.
     * Throws IOException on any failure; the caller turns that into an
     * honest "daemon unreachable" result.
     *
     * Order (v4): connect, read the nonce, THEN read the token file
     * and answer the challenge. The daemon logs the knock on connect,
     * so even a token failure leaves evidence on both sides.
     */
    private fun openAuthedSocket(): LocalSocket {
        val socket = LocalSocket()
        try {
            socket.connect(
                LocalSocketAddress(SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT)
            )
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            val out = socket.outputStream
            val input = DataInputStream(socket.inputStream)

            val first = readFrame(input)?.toString(Charsets.UTF_8)
                ?: throw IOException("connection-closed")
            if (first in DAEMON_ERRORS) throw IOException(first.removePrefix("err "))
            if (!first.startsWith("nonce ")) throw IOException("protocol-error")
            val nonce = hexDecode(first.substring(6).trim())
                ?: throw IOException("protocol-error")

            val tokenHex = TOKEN_PATHS.firstNotNullOfOrNull { path ->
                try {
                    val f = File(path)
                    if (f.canRead()) f.readText().trim().takeIf { it.isNotEmpty() } else null
                } catch (_: Exception) {
                    null
                }
            } ?: throw IOException("token-unreadable")
            val tokenKey = hexDecode(tokenHex) ?: throw IOException("token-invalid")

            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(tokenKey, "HmacSHA256"))
            val authHex = hexEncode(mac.doFinal(nonce))
            writeFrame(out, "auth $authHex".toByteArray(Charsets.UTF_8))
            return socket
        } catch (e: Exception) {
            try {
                socket.close()
            } catch (ignored: Exception) {
                // Closing a half-open socket is best-effort only.
            }
            throw e
        }
    }

    private fun writeFrame(out: OutputStream, payload: ByteArray) {
        val len = payload.size
        out.write(
            byteArrayOf(
                (len ushr 24).toByte(),
                (len ushr 16).toByte(),
                (len ushr 8).toByte(),
                len.toByte()
            )
        )
        out.write(payload)
        out.flush()
    }

    private fun readFrame(input: DataInputStream): ByteArray? {
        return try {
            val len = input.readInt()
            if (len < 0 || len > MAX_STDIN_BYTES + 4096) return null
            val buf = ByteArray(len)
            input.readFully(buf)
            buf
        } catch (e: Exception) {
            null
        }
    }

    private fun concat(chunks: List<ByteArray>): ByteArray {
        val total = chunks.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (chunk in chunks) {
            chunk.copyInto(out, pos)
            pos += chunk.size
        }
        return out
    }

    private fun hexDecode(s: String): ByteArray? {
        if (s.length % 2 != 0) return null
        val out = ByteArray(s.length / 2)
        var i = 0
        while (i < s.length) {
            val hi = Character.digit(s[i], 16)
            val lo = Character.digit(s[i + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i / 2] = ((hi shl 4) or lo).toByte()
            i += 2
        }
        return out
    }

    private fun hexEncode(bytes: ByteArray): String {
        val digits = "0123456789abcdef"
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(digits[v ushr 4])
            sb.append(digits[v and 0x0F])
        }
        return sb.toString()
    }
}

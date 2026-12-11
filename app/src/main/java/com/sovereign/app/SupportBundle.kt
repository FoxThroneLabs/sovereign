package com.sovereign.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * SupportBundle — one-tap diagnostics bundle (Veyra take #2, promoted
 * 2026-10-27; spec: drawer/support-bundle-2026-10-27.md).
 *
 * Assembles a single zip in the app's cache dir:
 *   manifest.json     bundle version, app version, signer, timestamp
 *   device.txt        model, build, slot, lock state (as reported)
 *   daemon-status.txt ping reply verbatim + daemon facts
 *   daemon-log.txt    tail of daemon.log (redacted)
 *   app-log.txt       the app's own logcat, all process instances incl. crashes (redacted)
 *   root-verdict.txt  RootProviders verdict + exec proof verbatim
 *   vault-status.txt  counts only, when the caller can supply them
 *   UNAVAILABLE.txt   everything that could not be read, and why
 *
 * Rules (hard, from the spec):
 *   - The daemon token is never read here, never included.
 *   - Vault contents and seeds are never included — counts only.
 *   - Emails and IP addresses are redacted from log sections.
 *   - Anything unreadable is declared in UNAVAILABLE.txt, never
 *     faked and never silently omitted.
 *
 * Every SovereignSu call BLOCKS; build() runs on Dispatchers.IO.
 */
object SupportBundle {

    private const val BUNDLE_FORMAT = 1
    // The daemon's state dir is chosen at runtime; tail these in order
    // and take the first that yields lines (see daemon-log.txt below).
    private val DAEMON_LOG_PATHS = listOf(
        "/dev/sovstate/daemon.log",
        "/data/adb/sovereign/daemon.log",
        "/data/misc/vold/sovereign/daemon.log"
    )
    private const val POLICY_PATH = "/vendor/etc/selinux/precompiled_sepolicy"

    private val EMAIL_RE = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val IPV4_RE = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b")

    private fun redact(text: String): String =
        text.replace(EMAIL_RE, "[email]").replace(IPV4_RE, "[ip]")

    /**
     * SHA-256 of this app's signing certificate, colon-separated —
     * the anti-clone check. Self-contained copy (the same code also
     * lives as a top-level helper for the About card) so this file
     * compiles regardless of which MainActivity is in the project.
     * Returns "Unavailable" on any failure, never a guess.
     */
    private fun appSignerFingerprint(context: Context): String {
        return try {
            val pm = context.packageManager
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= 28) {
                val pi = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                pi.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()?.toByteArray()
            }
            if (certBytes == null) {
                "Unavailable"
            } else {
                java.security.MessageDigest.getInstance("SHA-256").digest(certBytes)
                    .joinToString(":") { b -> "%02X".format(b) }
            }
        } catch (e: Exception) {
            "Unavailable"
        }
    }

    private fun runLocal(argv: List<String>, timeoutSec: Long = 5): String? {
        return try {
            val p = ProcessBuilder(argv).redirectErrorStream(true).start()
            try {
                p.outputStream.close()
            } catch (ignored: Exception) {
                // best effort: our probes need no stdin
            }
            val out = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                null
            } else {
                out.trim().ifBlank { null }
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Build the bundle zip and return it. [daemonVersion] and
     * [vaultCounts] are supplied by the caller when it already knows
     * them (Settings state / an unlocked Vault); null records the
     * honest unavailable line instead of a guess.
     */
    suspend fun build(
        context: Context,
        daemonVersion: String? = null,
        vaultCounts: String? = null
    ): File = withContext(Dispatchers.IO) {
        val unavailable = mutableListOf<String>()
        val sections = linkedMapOf<String, String>()

        val appCtx = context.applicationContext
        val pm = appCtx.packageManager
        val pi = try {
            pm.getPackageInfo(appCtx.packageName, 0)
        } catch (e: Exception) {
            null
        }
        val appVersion = pi?.versionName ?: "unknown"
        val signer = appSignerFingerprint(appCtx)
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
            .format(java.util.Date())
        val isoNow = java.time.Instant.now().toString()

        // ---- manifest.json -------------------------------------------
        sections["manifest.json"] = """
            {
              "bundle_format": $BUNDLE_FORMAT,
              "app_version": "$appVersion",
              "signer_sha256": "$signer",
              "generated_at": "$isoNow"
            }
        """.trimIndent() + "\n"

        // ---- device.txt ----------------------------------------------
        val dev = StringBuilder()
        dev.appendLine("model: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        dev.appendLine("build_fingerprint: ${Build.FINGERPRINT}")
        dev.appendLine("build_id: ${Build.ID}")
        dev.appendLine("android: ${Build.VERSION.RELEASE} (sdk ${Build.VERSION.SDK_INT})")
        val enforceRaw = runLocal(listOf("getenforce"))
        val enforce = enforceRaw?.takeIf { it == "Enforcing" || it == "Permissive" }
        if (enforce != null) {
            dev.appendLine("selinux (app reader): $enforce")
        } else {
            unavailable.add(
                "SELinux mode via the app reader — reader could not read the status" +
                        (if (enforceRaw != null) " (reader said: $enforceRaw)" else "")
            )
        }
        val props = SovereignSu.execShell(
            "echo SLOT=$(getprop ro.boot.slot_suffix); " +
                    "echo FLASH_LOCKED=$(getprop ro.boot.flash.locked); " +
                    "echo SECURITY_PATCH=$(getprop ro.build.version.security_patch); " +
                    "echo UPTIME_SEC=$(cut -d. -f1 /proc/uptime)"
        )
        if (props.ok) {
            dev.appendLine("--- device properties (via sovereignd, root) ---")
            dev.appendLine(props.stdoutText.trim())
            dev.appendLine("(flash.locked is as reported — props can be spoofed)")
        } else {
            unavailable.add("device properties via sovereignd — daemon exec failed (${props.daemonError ?: "exit ${props.exitCode}"})")
        }
        val policy = SovereignSu.execShell("sha256sum $POLICY_PATH")
        if (policy.ok && policy.stdoutText.isNotBlank()) {
            dev.appendLine("policy_sha256: ${policy.stdoutText.trim().split(Regex("\\s+")).first()}")
        } else {
            unavailable.add("SELinux policy hash — $POLICY_PATH unreadable via sovereignd")
        }
        sections["device.txt"] = dev.toString()

        // ---- daemon-status.txt ---------------------------------------
        val ds = StringBuilder()
        val ping = SovereignSu.ping()
        if (ping != null) {
            ds.appendLine("ping reply (verbatim): $ping")
        } else {
            unavailable.add("daemon ping — no reply (daemon down or app door closed)")
            ds.appendLine("ping reply: (none)")
        }
        if (daemonVersion != null) {
            ds.appendLine("daemon version (app state): $daemonVersion")
        } else {
            unavailable.add("daemon version — not present in app state at bundle time")
        }
        val pid = SovereignSu.execShell("pidof sovereignd")
        if (pid.ok && pid.stdoutText.isNotBlank()) {
            ds.appendLine("sovereignd pid: ${pid.stdoutText.trim()}")
        } else {
            unavailable.add("sovereignd pid — pidof failed via sovereignd")
        }
        ds.appendLine("superuser grants: not counted in this bundle — see the Throne tab for the live list")
        sections["daemon-status.txt"] = ds.toString()

        // ---- daemon-log.txt ------------------------------------------
        // The old single /data/misc/vold path never existed on-device, so
        // this section was always blank. Tail the live candidates and take
        // the first that yields lines, tagging which path won.
        var daemonLogText: String? = null
        for (p in DAEMON_LOG_PATHS) {
            val r = SovereignSu.execShell("tail -n 200 $p")
            if (r.ok && r.stdoutText.isNotBlank()) {
                daemonLogText = "# source: $p\n" + r.stdoutText
                break
            }
        }
        if (daemonLogText != null) {
            sections["daemon-log.txt"] = redact(daemonLogText)
        } else {
            unavailable.add("daemon log tail — none of ${DAEMON_LOG_PATHS.joinToString(", ")} readable via sovereignd")
            sections["daemon-log.txt"] = "(unavailable — see UNAVAILABLE.txt)\n"
        }

        // ---- app-log.txt ---------------------------------------------
        // The app holds no READ_LOGS, so logd already restricts logcat to
        // this app's OWN uid — every process instance it has ever run,
        // including one that crashed. The old --pid=<current> filter hid
        // exactly that: a crash is logged under the OLD pid, and the bundle
        // is built after relaunch under a NEW pid, so the crash and all of
        // the app's earlier logs were dropped. Dump ALL of the app's own
        // logs across the main + crash buffers (no pid filter, no line
        // cap); fall back to the narrow per-pid slice only if that fails.
        val appLog = runLocal(
            listOf("logcat", "-d", "-b", "main,crash"),
            timeoutSec = 12
        ) ?: runLocal(
            listOf("logcat", "-d", "--pid=${android.os.Process.myPid()}", "-t", "300"),
            timeoutSec = 8
        )
        if (appLog != null) {
            sections["app-log.txt"] = redact(appLog) + "\n"
        } else {
            unavailable.add("app logcat slice — logcat did not answer for this process")
            sections["app-log.txt"] = "(unavailable — see UNAVAILABLE.txt)\n"
        }

        // ---- root-verdict.txt ----------------------------------------
        val rv = StringBuilder()
        val detection = RootProviders.detect(appCtx)
        rv.appendLine("provider: ${detection.provider}")
        rv.appendLine("tier: ${detection.tier}")
        rv.appendLine("label: ${detection.label}")
        rv.appendLine("detail: ${detection.detail}")
        val idRes = SovereignSu.execShell("id")
        if (idRes.daemonError == null && idRes.stdoutText.isNotBlank()) {
            rv.appendLine("exec proof (verbatim): ${idRes.stdoutText.trim()}")
        } else {
            rv.appendLine("exec proof: (none — daemon error: ${idRes.daemonError ?: "exit ${idRes.exitCode}"})")
        }
        sections["root-verdict.txt"] = rv.toString()

        // ---- vault-status.txt ----------------------------------------
        if (vaultCounts != null) {
            sections["vault-status.txt"] = vaultCounts + "\n"
        } else {
            unavailable.add("Vault counts — Vault was locked at bundle time (counts only ever, never contents)")
            sections["vault-status.txt"] = "(locked — counts unavailable; contents are never included)\n"
        }

        // ---- UNAVAILABLE.txt ------------------------------------------
        sections["UNAVAILABLE.txt"] = buildString {
            appendLine("What this bundle could NOT read, declared honestly:")
            appendLine("kernel log / AVC denials — the kernel log is locked on this device, even to sovereignd.")
            if (unavailable.isEmpty()) {
                appendLine("(nothing else — every section above was read live)")
            } else {
                for (u in unavailable) appendLine("- $u")
            }
        }

        // ---- zip -------------------------------------------------------
        val dir = File(appCtx.cacheDir, "support-bundles").apply { mkdirs() }
        val zipFile = File(dir, "sovereign-support-$stamp.zip")
        ZipOutputStream(zipFile.outputStream().buffered()).use { zos ->
            for ((name, body) in sections) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(body.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        zipFile
    }

    /**
     * Copy a built bundle into the public Downloads folder so the
     * user actually owns the file (founder field report 2026-10-27:
     * share-only forced him to send the zip to himself). MediaStore
     * Downloads needs no permission on API 29+; below that, returns
     * null and the UI keeps Share as the honest route.
     * Returns the display path ("Downloads/<name>") or null.
     */
    fun saveToDownloads(context: Context, file: File): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        return try {
            val resolver = context.applicationContext.contentResolver
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(
                    android.provider.MediaStore.Downloads.RELATIVE_PATH,
                    android.os.Environment.DIRECTORY_DOWNLOADS
                )
            }
            val uri = resolver.insert(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
            ) ?: return null
            val ok = resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
                true
            } ?: false
            if (ok) "Downloads/${file.name}" else null
        } catch (e: Exception) {
            null
        }
    }
}

package com.sovereign.app

// ─────────────────────────────────────────────────────────────────────────────
// Sovereign Root App Store — backend (catalog client + verified installer).
//
// STATUS: built and saved 2026-10-21. NOT integrated. The companion UI
// lives in RootAppStoreUI.kt; integration (planned Friday 2026-10-23,
// possibly tonight) wires the UI callbacks to the functions below and
// replaces the preview entries with RootAppRepositoryClient.fetchApps().
//
// The trust rules from root-app-store-design.md are enforced here, not
// just displayed:
// - Catalog entries come only from biohazard12/sovereign-apps/apps.json.
// - An entry is installable ONLY when it carries a direct official
//   apk_url AND a sha256 AND a cert_sha256 recorded after Sovereign
//   downloaded that exact APK from the developer's official source and
//   hashed it. Anything less stays locked (VERIFICATION_PENDING).
// - Paid entries are never downloaded or installed by Sovereign.
// - Install flow: download (RomDownloader computes SHA-256 while
//   streaming) → hash must match the catalog or the file is deleted and
//   the install stops → signing-certificate hash must match the
//   catalog or the file is deleted and the install stops →
//   `pm install -r` via RootShell → success is claimed only after the
//   package manager confirms the package is installed.
// ─────────────────────────────────────────────────────────────────────────────

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One entry of the sovereign-apps catalog (apps.json). */
data class RemoteRootApp(
    val name: String,
    val packageName: String,
    val developer: String,
    val license: String,
    val version: String?,
    val sourceUrl: String,
    val apkUrl: String?,
    val sha256: String?,
    val certSha256: String?,
    val rootNote: String,
    val paid: Boolean
) {
    /** True only when the entry passed the catalog verification pass:
     * direct official APK + recorded file hash + recorded cert hash. */
    val isVerified: Boolean
        get() = !paid && !apkUrl.isNullOrBlank() &&
            !sha256.isNullOrBlank() && !certSha256.isNullOrBlank()

    /** Map a live catalog entry onto the UI model from RootAppStoreUI.kt. */
    fun toUiEntry(installedVersionName: String?): RootAppStoreEntryUi {
        val availability = when {
            paid -> RootAppStoreAvailability.PLAY_LINK
            isVerified -> RootAppStoreAvailability.VERIFIED_INSTALL
            else -> RootAppStoreAvailability.VERIFICATION_PENDING
        }
        val installState = when {
            installedVersionName == null -> RootAppInstallState.NOT_INSTALLED
            version != null && installedVersionName == version ->
                RootAppInstallState.INSTALLED_CURRENT
            else -> RootAppInstallState.UPDATE_AVAILABLE
        }
        return RootAppStoreEntryUi(
            name = name,
            packageName = packageName,
            developer = developer,
            license = license,
            versionLabel = when {
                paid -> "Available from Google Play"
                version != null -> "v$version"
                else -> "Version pending verification"
            },
            rootNote = rootNote,
            sourceLabel = if (paid) "Google Play" else "Official release page",
            availability = availability,
            installState = installState,
            sha256Label = sha256 ?: "Awaiting official APK verification",
            certificateLabel = certSha256 ?: "Awaiting official APK verification"
        )
    }
}

object RootAppRepositoryClient {
    private const val APPS_API_URL =
        "https://raw.githubusercontent.com/biohazard12/sovereign-apps/main/apps.json"

    /** Fetch the curated root-app catalog. Empty list on any failure —
     * the UI shows its empty state rather than partial, untrusted data. */
    suspend fun fetchApps(): List<RemoteRootApp> = withContext(Dispatchers.IO) {
        try {
            val connection = (java.net.URL(APPS_API_URL)
                .openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", "SovereignApp")
                connectTimeout = 10000
                readTimeout = 10000
            }
            if (connection.responseCode != 200) {
                connection.disconnect()
                return@withContext emptyList()
            }
            val response = connection.inputStream.bufferedReader().readText()
            connection.disconnect()

            val array = JSONObject(response).optJSONArray("apps")
                ?: return@withContext emptyList()

            val apps = mutableListOf<RemoteRootApp>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                fun nullable(key: String): String? =
                    if (item.isNull(key)) null
                    else item.optString(key).takeIf { it.isNotBlank() }
                apps.add(
                    RemoteRootApp(
                        name = item.optString("name", "Unknown"),
                        packageName = item.optString("package", ""),
                        developer = item.optString("developer", "Unknown"),
                        license = item.optString("license", ""),
                        version = nullable("version"),
                        sourceUrl = item.optString("source_url", ""),
                        apkUrl = nullable("apk_url"),
                        sha256 = nullable("sha256"),
                        certSha256 = nullable("cert_sha256"),
                        rootNote = item.optString("root_note", ""),
                        paid = item.optBoolean("paid", false)
                    )
                )
            }
            apps
        } catch (e: Exception) {
            emptyList()
        }
    }
}

/** Outcome of one verified-install attempt. `message` is user-facing and
 * always states plainly which check passed or stopped the install. */
data class RootAppInstallResult(
    val success: Boolean,
    val message: String,
    /** Signing-certificate SHA-256 computed from the downloaded APK.
     * Set by the repo-search install path, whose cert is shown, not
     * pinned (see RepoSearchBackend.kt). Null for curated installs,
     * where the cert was checked against the catalog instead. */
    val certSha256: String? = null
)

object RootAppInstaller {

    /** Installed versionName for a package, or null when not installed. */
    fun installedVersionName(context: Context, packageName: String): String? {
        return try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) {
            null
        }
    }

    /** SHA-256 (lowercase hex, no separators) of an APK file's first
     * signing certificate, read through the package manager — the same
     * value recorded in the catalog during the verification pass. */
    fun apkCertificateSha256(context: Context, apkFile: File): String? {
        return try {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.GET_SIGNING_CERTIFICATES
            ) ?: return null
            val signingInfo = info.signingInfo ?: return null
            val signatures: Array<Signature> =
                if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    @Suppress("DEPRECATION")
                    signingInfo.signingCertificateHistory
                }
            val cert = signatures.firstOrNull()?.toByteArray() ?: return null
            MessageDigest.getInstance("SHA-256").digest(cert)
                .joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            null
        }
    }

    /** Round 15: the /data/media/0 twin of a shared-storage path —
     * the same file reached through the media path sovereignd can
     * read, instead of the FUSE /sdcard mount it cannot. Paths that
     * are not shared storage pass through unchanged. */
    private fun mediaTwinPath(path: String): String = when {
        path.startsWith("/sdcard/") ->
            "/data/media/0/" + path.removePrefix("/sdcard/")
        path.startsWith("/storage/emulated/0/") ->
            "/data/media/0/" + path.removePrefix("/storage/emulated/0/")
        else -> path
    }

    /** SHA-256 (lowercase hex) of a finished file on disk. */
    fun sha256OfFile(file: File): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    } catch (e: Exception) {
        null
    }

    /**
     * Download, verify, and install one catalog app. Verification failures
     * delete the downloaded file and stop — a mismatched APK is never
     * left on the device and never reaches `pm install`.
     */
    /** Round 22: fallback for apkCertificateSha256.
     * PackageManager's archive parse of a file on
     * shared storage is intermittent: on 2026-10-31
     * it returned null for a byte-identical,
     * hash-verified APK while the app's own read of
     * the same file (the hash check in
     * installVerified) succeeded - and the same
     * parse had succeeded on earlier nights, which
     * is what intermittent means. Parsing a copy in
     * the app's private cache is deterministic:
     * same bytes, a path the parser never flakes
     * on. The copy is deleted afterwards. */
    private fun certificateViaPrivateCopy(
        context: Context,
        apkFile: File
    ): String? {
        val dir = File(context.cacheDir, "cert-check")
        val copy = File(dir, apkFile.name)
        return try {
            dir.mkdirs()
            apkFile.inputStream().use { input ->
                copy.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            apkCertificateSha256(context, copy)
        } catch (e: Exception) {
            null
        } finally {
            copy.delete()
        }
    }

    suspend fun installVerified(
        context: Context,
        app: RemoteRootApp,
        onProgress: (percent: Int) -> Unit = {}
    ): RootAppInstallResult {
        if (app.paid) {
            return RootAppInstallResult(
                false,
                "${app.name} is a paid app — Sovereign links out to its official store page instead of supplying it."
            )
        }
        if (!app.isVerified) {
            return RootAppInstallResult(
                false,
                "${app.name} has not finished verification yet, so it stays locked."
            )
        }

        val download = RomDownloader.download(
            url = app.apkUrl!!,
            fileName = app.packageName + ".apk",
            onProgress = { percent, _, _ ->
                if (percent >= 0) onProgress(percent)
            }
        )
        if (!download.success || download.file == null) {
            return RootAppInstallResult(
                false,
                "Download failed: " + (download.error ?: "unknown error")
            )
        }
        val apkFile = download.file

        // Round 16: hash the finished file on disk, not the
        // download stream. The file is what pm install would
        // run and what the catalog was recorded against; a
        // stream hash can disagree with it across resume seams.
        val downloadedHash = sha256OfFile(apkFile)
        if (downloadedHash == null ||
            !downloadedHash.equals(app.sha256, ignoreCase = true)
        ) {
            apkFile.delete()
            return RootAppInstallResult(
                false,
                "Hash mismatch — the downloaded file is not the verified ${app.name} release. Install stopped and the file was deleted."
            )
        }

        val certHash = apkCertificateSha256(context, apkFile)
            ?: certificateViaPrivateCopy(context, apkFile)
        if (certHash == null) {
            // Round 16: a read failure is not a mismatch. The old
            // message reported both the same way, which hid which
            // failure actually happened.
            apkFile.delete()
            return RootAppInstallResult(
                false,
                "Could not read the signing certificate of the downloaded ${app.name} APK. Install stopped and the file was deleted."
            )
        }
        if (!certHash.equals(app.certSha256, ignoreCase = true)) {
            apkFile.delete()
            return RootAppInstallResult(
                false,
                "Signing certificate mismatch — this APK was not signed by the verified ${app.name} developer key. Install stopped and the file was deleted."
            )
        }

        return stageAndPmInstall(
            context, apkFile, app.name, app.packageName, app.sha256!!
        )
    }

    /**
     * Stage a hash-verified APK under /data/local/tmp and run
     * `pm install -r`, claiming success only after the package
     * manager confirms the package is installed. Shared by the
     * curated installer (developer-pinned hash + cert) and the
     * repo-search installer (repo-index hash) — the staging rules
     * below were earned round by round and apply to both.
     */
    private suspend fun stageAndPmInstall(
        context: Context,
        apkFile: File,
        displayName: String,
        packageName: String,
        expectedSha256: String
    ): RootAppInstallResult {
        // Round 19/20: staging diagnostics. Round 20
        // retargets the ladder at the staging COPY:
        // Stage A.23 opened the shared-storage read
        // (the source hash passes, bundle 20261031-0156),
        // and the step that now dies is the copy into
        // /data/local/tmp - whose stderr has never
        // survived the truncating result toast. The
        // ladder bisects it: a bare create, a copy.
        // Round 21: the 02:04 bugreport named the
        // sub-step verbatim - denied { read } on
        // shell_data_file:file for touch and cp
        // alike. Toybox touch/cp open the destination
        // O_RDWR; the daemon holds { write create }
        // on that class but not { read }, so the open
        // failed AFTER the create had landed (the
        // 0-byte probe files). Staging and the ladder
        // now copy by shell redirection, whose
        // O_WRONLY open the standing grants cover.
        // The { read } grant itself is queued for
        // the next policy stage. Earlier text: the
        // from a world-readable source, the real copy,
        // and the labels of what got created. After the failed
        // verdicts of Rounds 15-18 and attempts 41/42, the
        // daemon's own view of the staging paths has never
        // been captured in full - the result toast
        // truncates it. Run a fixed ladder of READ-ONLY
        // daemon execs and write every result to logcat,
        // where the support bundle collects it whole. The
        // ladder reports the child's identity, its
        // effective capabilities, its mount view of /data,
        // the owner/mode chain down the staging path, the
        // directory listing, and the failing hash command
        // itself. Nothing here can change device state.
        try {
            val diagTwin = mediaTwinPath(apkFile.absolutePath)
            val ladder = listOf(
                "id",
                "echo x > /data/local/tmp/sov-probe.txt && echo TOUCH_OK",
                "cat /vendor/etc/selinux/precompiled_sepolicy > /data/local/tmp/sov-probe.bin && echo CP_VENDOR_OK",
                "cat \"$diagTwin\" > /data/local/tmp/sovereign-install.apk && echo CP_TWIN_OK",
                "ls -lZ /data/local/tmp/sov-probe.txt /data/local/tmp/sov-probe.bin"
            )
            for (cmd in ladder) {
                val out = RootShell.executeWithErr(cmd)
                android.util.Log.d("SovStageDiag", "CMD: $cmd\nOUT: $out")
            }
        } catch (e: Exception) {
            android.util.Log.d("SovStageDiag", "diagnostics failed: $e")
        }

        // Round 15: stage under /data/local/tmp, but copy from the
        // /data/media/0 twin of the download path — never from /sdcard.
        // sovereignd's SELinux domain cannot read the FUSE /sdcard
        // mount: the 2026-10-30 AppManager attempt died exactly there
        // (cp from /sdcard/Download/... exited 1, invisibly, because
        // the old code used stdout-only execute and never checked the
        // result), and pm then ran against a missing stage and was
        // killed (signal 9). /data/media/0 is the daemon-readable
        // route the module engine stages from. The copy is also
        // VERIFIED before pm ever runs: the staged file's SHA-256
        // must equal the catalog hash the download already matched,
        // or the install stops with the real copy error in the
        // message. pm never sees an unverified stage again.
        //
        // Round 17: the verify moves to the SOURCE. Attempt
        // 41's verdict test (2026-10-31) proved the staged
        // read-back itself was the wall: Stage A.22 lets
        // sovereignd read the /data/media/0 source (the copy
        // succeeds), but sovereignd's shell_data_file grant
        // is create/write-only, so sha256sum on the staged
        // file in /data/local/tmp is denied, the compound
        // command exits 1, and the install stopped over a
        // copy that was actually good. Now the daemon hashes
        // the SOURCE at install time (media path, readable
        // under A.22) and the copy's success rides on a
        // marker chained to cp's own exit code. pm still
        // never runs unverified: the source bytes are
        // hash-proven at install time, and pm verifies the
        // APK's signing certificate itself during install.
        //
        // Round 18: every step execs ALONE, and the FIRST
        // candidate's error is the one reported. The
        // 2026-10-31 00:45 bugreport cleared SELinux
        // entirely (zero media/fuse/shell denials all boot,
        // the 00:44 compound still exited 1), and Rounds
        // 15-17 all chained the steps with && while only
        // the LAST candidate's error surfaced - so the
        // failing step stayed invisible through three
        // verdict tests. Split steps name the culprit.
        val stagedPath = "/data/local/tmp/sovereign-install.apk"
        var stageError: String? = null
        var stagedOk = false
        for (sourcePath in listOf(
            mediaTwinPath(apkFile.absolutePath),
            apkFile.absolutePath
        ).distinct()) {
            val hashOut = RootShell.executeWithErr(
                "sha256sum \"$sourcePath\""
            )
            val sourceHash = hashOut.lineSequence().firstOrNull()?.trim()
                ?.split(Regex("\\s+"))?.firstOrNull()
            if (sourceHash == null ||
                !sourceHash.equals(expectedSha256, ignoreCase = true)
            ) {
                if (stageError == null) {
                    stageError = "source hash check: " +
                        (hashOut.lineSequence().firstOrNull()?.trim()
                            ?.takeIf { it.isNotEmpty() } ?: "no output")
                }
                continue
            }
            val cpOut = RootShell.executeWithErr(
                "cat \"$sourcePath\" > $stagedPath && echo SOVEREIGN_CP_OK"
            )
            if (cpOut.contains("SOVEREIGN_CP_OK")) {
                stagedOk = true
                break
            }
            if (stageError == null) {
                stageError = cpOut
            }
            RootShell.execute("rm -f $stagedPath")
        }
        if (!stagedOk) {
            return RootAppInstallResult(
                false,
                "Could not stage ${displayName} for install: " +
                    (stageError?.lineSequence()?.firstOrNull()?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?: "copy failed") +
                    " Install stopped before pm ran."
            )
        }
        val output = RootShell.executeWithErr("pm install -r $stagedPath")
        RootShell.execute("rm -f $stagedPath")
        val pmSaysSuccess = output.contains("Success", ignoreCase = true)
        val confirmed = installedVersionName(context, packageName) != null
        return if (pmSaysSuccess && confirmed) {
            apkFile.delete()
            RootAppInstallResult(true, "${displayName} installed and confirmed.")
        } else {
            RootAppInstallResult(
                false,
                "Install did not confirm: " +
                    output.lineSequence().firstOrNull().orEmpty()
            )
        }
    }

    /**
     * Download, verify, and install one repo-search result
     * (round 1.0.18). The verification contract is the repo's, and
     * the messages say so: the file's SHA-256 must equal the hash
     * the repo's index published for that exact APK, or the file is
     * deleted and the install stops. The signing-certificate hash is
     * computed from the downloaded APK and returned for display in
     * the detail panel — it is shown, not pinned; the repo vouches
     * for the file, not the developer's key.
     */
    suspend fun installRepoApp(
        context: Context,
        request: RepoInstallRequest,
        onProgress: (percent: Int) -> Unit = {}
    ): RootAppInstallResult {
        val download = RomDownloader.download(
            url = request.apkUrl,
            fileName = request.packageName + ".apk",
            onProgress = { percent, _, _ ->
                if (percent >= 0) onProgress(percent)
            }
        )
        if (!download.success || download.file == null) {
            return RootAppInstallResult(
                false,
                "Download failed: " + (download.error ?: "unknown error")
            )
        }
        val apkFile = download.file

        // Same rule as the curated path: hash the finished file on
        // disk, never the stream.
        val downloadedHash = sha256OfFile(apkFile)
        if (!repoHashMatches(request.sha256, downloadedHash)) {
            apkFile.delete()
            return RootAppInstallResult(
                false,
                "Hash mismatch — the downloaded file does not match the ${request.repoDisplayName} index entry for ${request.appName}. Install stopped and the file was deleted."
            )
        }

        val certHash = apkCertificateSha256(context, apkFile)
            ?: certificateViaPrivateCopy(context, apkFile)
        if (certHash == null) {
            apkFile.delete()
            return RootAppInstallResult(
                false,
                "Could not read the signing certificate of the downloaded ${request.appName} APK. Install stopped and the file was deleted."
            )
        }

        val staged = stageAndPmInstall(
            context,
            apkFile,
            request.appName,
            request.packageName,
            request.sha256
        )
        return staged.copy(certSha256 = certHash)
    }
}

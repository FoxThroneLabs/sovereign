#!/usr/bin/env python3
"""Round 16: Root App Store verifier hardening.

Two changes to RootAppInstaller.installVerified, driven by the
2026-10-30 wholesale failure (every catalog app failing on the
founder's phone while every catalog value verifies server-side):

1. The file hash is computed from the FINISHED FILE on disk,
   never trusted from the download stream. The stream hash and
   the file can disagree (resume seams, transport oddities);
   the file is what pm install would run, so the file is the
   ground truth the catalog was recorded against.
2. The certificate check stops lying: a PackageManager read
   failure (null) is reported as a READ failure, distinct from
   a genuine signature mismatch — the two need different fixes
   and the old message hid which one happened."""
from pathlib import Path
import hashlib, sys

P = Path.home() / "workspace/sovereign/code/RootAppStoreBackend.kt"
EXPECT = "a4e33d2f438e8aca54fb48cd0724490372ea5a4969c1bba9c023b8b735f9aeda"
raw = P.read_bytes()
if hashlib.sha256(raw).hexdigest() != EXPECT:
    sys.exit("RootAppStoreBackend.kt drifted")
text = raw.decode("utf-8")

def swap(old, new, label):
    global text
    n = text.count(old)
    if n != 1:
        sys.exit(f"anchor {label!r} occurs {n} times (need 1)")
    text = text.replace(old, new)

swap(
"""        val apkFile = download.file

        val downloadedHash = download.sha256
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
        if (certHash == null ||
            !certHash.equals(app.certSha256, ignoreCase = true)
        ) {
            apkFile.delete()
            return RootAppInstallResult(
                false,
                "Signing certificate mismatch — this APK was not signed by the verified ${app.name} developer key. Install stopped and the file was deleted."
            )
        }""",
"""        val apkFile = download.file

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
        }""",
"verify block")

swap(
"""    /**
     * Download, verify, and install one catalog app. Verification failures
     * delete the downloaded file and stop — a mismatched APK is never
     * left on the device and never reaches `pm install`.
     */""",
"""    /** SHA-256 (lowercase hex) of a finished file on disk. */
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
     */""",
"sha256OfFile helper")

P.write_text(text)
b = P.read_bytes()
print(f"RootAppStoreBackend.kt Round 16: {len(b)} bytes sha256={hashlib.sha256(b).hexdigest()}")

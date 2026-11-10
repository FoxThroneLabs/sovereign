#!/usr/bin/env python3
"""Round 15: RomDownloader resume-append fix.

Located bug (2026-10-30, from the founder's on-device hash
mismatch): when a stale .part exists, download() sends a Range
request — but if the server answers 200 (full body, Range
ignored), the old code still opened the .part in APPEND mode
and wrote the whole body after the stale bytes, producing a
guaranteed-corrupt file whose hash could never match. Fix:
a 200 answer always restarts the file from zero (partial
deleted, no append, stream hashed); only a true 206 resumes."""
from pathlib import Path
import hashlib, sys

P = Path.home() / "workspace/sovereign/RomDownloader.kt"
text = P.read_text()

def swap(old, new, label):
    global text
    n = text.count(old)
    if n != 1:
        sys.exit(f"anchor {label!r} occurs {n} times (need 1)")
    text = text.replace(old, new)

swap(
"""            val code = connection.responseCode
            // 206 = resumed partial content, 200 = fresh download
            if (code != 200 && code != 206) {
                return@withContext DownloadResult(false, null, null, 0, "HTTP $code")
            }

            val totalSize = when {
                code == 206 -> resumeFrom + connection.contentLengthLong
                connection.contentLengthLong > 0 -> connection.contentLengthLong
                else -> -1L
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = resumeFrom

            connection.inputStream.use { input ->
                FileOutputStream(partial, /* append = */ resumeFrom > 0).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var read: Int
                    var lastPercent = -1
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        if (resumeFrom == 0L) {
                            // only hash a complete fresh stream (resumed hashes are computed after)
                            digest.update(buffer, 0, read)
                        }
                        downloaded += read""",
"""            val code = connection.responseCode
            // 206 = resumed partial content, 200 = fresh download
            if (code != 200 && code != 206) {
                return@withContext DownloadResult(false, null, null, 0, "HTTP $code")
            }

            // Round 15: only a true 206 resumes. A 200 means the
            // server ignored the Range request and is sending the
            // WHOLE body — appending it to a stale .part (the old
            // behavior) guaranteed a corrupt file and a hash
            // mismatch. Restart from zero instead.
            val effectiveResume = if (code == 206) resumeFrom else 0L
            if (effectiveResume == 0L && resumeFrom > 0) {
                partial.delete()
            }

            val totalSize = when {
                code == 206 -> resumeFrom + connection.contentLengthLong
                connection.contentLengthLong > 0 -> connection.contentLengthLong
                else -> -1L
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = effectiveResume

            connection.inputStream.use { input ->
                FileOutputStream(partial, /* append = */ effectiveResume > 0).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var read: Int
                    var lastPercent = -1
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        if (effectiveResume == 0L) {
                            // only hash a complete fresh stream (resumed hashes are computed after)
                            digest.update(buffer, 0, read)
                        }
                        downloaded += read""",
"resume logic")

swap(
"""            // If the hash wasn't streamed (resume case), compute it now from the finished file
            val sha = if (resumeFrom == 0L) {""",
"""            // If the hash wasn't streamed (resume case), compute it now from the finished file
            val sha = if (effectiveResume == 0L) {""",
"sha branch")

P.write_text(text)
b = P.read_bytes()
print(f"RomDownloader.kt Round 15: {len(b)} bytes sha256={hashlib.sha256(b).hexdigest()}")

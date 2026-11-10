#!/usr/bin/env python3
"""Round 14c (engine half): ModuleEngine gains copyPickedZip —
the content-resolver half of install-from-storage. Asserted."""
from pathlib import Path
import hashlib, sys

P = Path.home() / "workspace/sovereign/code/ModuleEngine.kt"
EXPECT = "b9d9fa0a8f8082eaacbd0db22976bc4aec24c1845029466684b3e431d8d9f1b9"
raw = P.read_bytes()
if hashlib.sha256(raw).hexdigest() != EXPECT:
    sys.exit("ModuleEngine.kt drifted from Round 14 state")
text = raw.decode("utf-8")

def swap(old, new, label):
    global text
    n = text.count(old)
    if n != 1:
        sys.exit(f"anchor {label!r} occurs {n} times (need 1)")
    text = text.replace(old, new)

swap(
"import android.content.Context\nimport android.util.Log",
"import android.content.Context\nimport android.net.Uri\nimport android.util.Log",
"imports")

swap(
"""    /**
     * Full install: unpack + validate here, root-copy into the""",
"""    /**
     * Copy a user-picked zip (content URI from the system picker)
     * into the app cache so the rest of the install flow can treat
     * it like any downloaded module file. Null when the URI cannot
     * be read. BLOCKS — call off the main thread.
     */
    fun copyPickedZip(context: Context, uri: Uri): File? {
        return try {
            val out = File(context.cacheDir, "module-picked-${System.currentTimeMillis()}.zip")
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { ins -> FileOutputStream(out).use { o -> ins.copyTo(o) } }
            if (out.length() > 0) out else null
        } catch (e: Exception) {
            Log.e(TAG, "copyPickedZip failed: ${e.message}")
            null
        }
    }

    /**
     * Full install: unpack + validate here, root-copy into the""",
"copyPickedZip")

P.write_text(text)
b = P.read_bytes()
print(f"ModuleEngine.kt Round 14c: {len(b)} bytes sha256={hashlib.sha256(b).hexdigest()}")

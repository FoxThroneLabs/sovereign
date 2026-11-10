#!/usr/bin/env python3
"""Round 14c (store half): ModuleStoreContent gains an
"Install from storage" button — system zip picker, engine route
on SOVEREINED, magisk route as the foreign fallback, mirroring
the catalog Install branches. Asserted on the Round 14b file."""
from pathlib import Path
import hashlib, sys

P = Path.home() / "workspace/sovereign/ModuleStore.kt"
EXPECT = "cbde62d0f29e0a23f802e9ac4ee4fb22ca34dc7a6816efb67e6cf4dcdcbe519e"
raw = P.read_bytes()
if hashlib.sha256(raw).hexdigest() != EXPECT:
    sys.exit("ModuleStore.kt drifted from Round 14b state")
text = raw.decode("utf-8")

def swap(old, new, label):
    global text
    n = text.count(old)
    if n != 1:
        sys.exit(f"anchor {label!r} occurs {n} times (need 1)")
    text = text.replace(old, new)

swap(
"import kotlinx.coroutines.launch",
"""import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch""",
"imports")

swap(
"""    val scope = rememberCoroutineScope()
    val context = LocalContext.current""",
"""    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // Round 14c: install a module zip the user already has on the
    // phone (outside the catalog). Same two routes as the catalog
    // Install button: the Module Engine on SOVEREINED devices,
    // magisk under a foreign root.
    val storageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                status = "Reading module zip..."
                val picked = withContext(Dispatchers.IO) {
                    ModuleEngine.copyPickedZip(context, uri)
                }
                if (picked == null) {
                    status = "Error: could not read the picked file"
                } else if (withContext(Dispatchers.IO) { ModuleEngine.isAvailable() }) {
                    status = "Installing via the Module Engine..."
                    val installRes = ModuleEngine.installZip(context, picked)
                    status = if (installRes.startsWith("Error")) {
                        installRes
                    } else {
                        "Module $installRes installed — reboot to activate!"
                    }
                } else {
                    status = "Flashing..."
                    val out = RootShell.execute(
                        "magisk --install-module " + picked.absolutePath
                    )
                    status = if (
                        out.contains("Success", ignoreCase = true) ||
                        out.contains("Done", ignoreCase = true)
                    ) {
                        "Module installed — reboot to activate!"
                    } else {
                        "Flash finished: " + out.lineSequence().firstOrNull().orEmpty()
                    }
                }
            }
        }
    }""",
"storage launcher")

swap(
"""        status?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, color = Color(0xFFF97316), fontSize = 13.sp)
        }""",
"""        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = { storageLauncher.launch("application/zip") },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35))
        ) {
            Text("Install from storage", color = Color(0xFFF97316), fontSize = 13.sp)
        }

        status?.let {
            Spacer(modifier = Modifier.height(6.dp))
            Text(it, color = Color(0xFFF97316), fontSize = 13.sp)
        }""",
"storage button")

P.write_text(text)
b = P.read_bytes()
print(f"ModuleStore.kt Round 14c: {len(b)} bytes sha256={hashlib.sha256(b).hexdigest()}")

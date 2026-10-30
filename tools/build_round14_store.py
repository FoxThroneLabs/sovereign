#!/usr/bin/env python3
"""Round 14b: rewire ModuleStore.kt's install button to the Module
Engine. Asserted transforms only. On SOVEREINED devices installs go
through ModuleEngine.installZip (daemon-validated); the magisk
route remains only as the foreign-root fallback."""
from pathlib import Path
import hashlib, sys

P = Path.home() / "workspace/sovereign/ModuleStore.kt"
text = P.read_text()

def swap(old, new, label):
    global text
    n = text.count(old)
    if n != 1:
        sys.exit(f"anchor {label!r} occurs {n} times (need 1)")
    text = text.replace(old, new)

swap(
""" * Real Module Store UI -- lists the curated catalog from ModuleRepositoryClient
 * and installs modules fully in-app: download the zip (RomDownloader),
 * flash it (magisk --install-module via RootShell), report the result.""",
""" * Real Module Store UI -- lists the curated catalog from ModuleRepositoryClient
 * and installs modules fully in-app: download the zip (RomDownloader),
 * install it through sovereignd's Module Engine (ModuleEngine) on
 * SOVEREINED devices, or flash it (magisk --install-module via
 * RootShell) under a foreign root, then report the result.""",
"doc header")

swap(
"import kotlinx.coroutines.launch",
"""import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext""",
"imports")

swap(
"""    var progress by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()""",
"""    var progress by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current""",
"context val")

swap(
"""                                if (result.success && result.file != null) {
                                    status = "Flashing ${module.name}..."
                                    val out = RootShell.execute(
                                        "magisk --install-module " + result.file.absolutePath
                                    )
                                    status = if (
                                        out.contains("Success", ignoreCase = true) ||
                                        out.contains("Done", ignoreCase = true)
                                    ) {
                                        "${module.name} installed — reboot to activate!"
                                    } else {
                                        "Flash finished: " + out.lineSequence().firstOrNull().orEmpty()
                                    }
                                } else {""",
"""                                if (result.success && result.file != null) {
                                    if (withContext(Dispatchers.IO) { ModuleEngine.isAvailable() }) {
                                        status = "Installing ${module.name} via the Module Engine..."
                                        val installRes = ModuleEngine.installZip(context, result.file)
                                        status = if (installRes == module.id) {
                                            "${module.name} installed — reboot to activate!"
                                        } else {
                                            installRes
                                        }
                                    } else {
                                        status = "Flashing ${module.name}..."
                                        val out = RootShell.execute(
                                            "magisk --install-module " + result.file.absolutePath
                                        )
                                        status = if (
                                            out.contains("Success", ignoreCase = true) ||
                                            out.contains("Done", ignoreCase = true)
                                        ) {
                                            "${module.name} installed — reboot to activate!"
                                        } else {
                                            "Flash finished: " + out.lineSequence().firstOrNull().orEmpty()
                                        }
                                    }
                                } else {""",
"install block")

P.write_text(text)
b = P.read_bytes()
print(f"ModuleStore.kt Round 14b: {len(b)} bytes sha256={hashlib.sha256(b).hexdigest()}")

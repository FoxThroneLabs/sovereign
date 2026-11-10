#!/usr/bin/env python3
"""Build Round 14 (Module Engine app side) from the Round 13 mirror.

Asserted transforms only; every anchor must occur exactly once.
Round 14 wires MainActivity to sovereignd's Module Engine:
  1. getInstalledModules() reads the engine ledger FIRST on
     SOVEREINED devices and merges the foreign /data/adb/modules
     tree after it (foreign modules keep working and stay listed;
     the engine never claims them). Engine-owned ids are tracked
     in sovereignEngineModuleIds.
  2. The module.prop detail read tries the engine tree first.
  3. Both Modules screens route enable/disable through the engine
     for engine-owned ids; foreign ids keep the flag-file route.
  4. REMOVE routes through the engine for engine-owned ids.
  5. The store UPDATE button installs through ModuleEngine on
     SOVEREINED devices; the magisk route remains ONLY as the
     foreign-root fallback.
"""
from pathlib import Path
import hashlib
import sys

BASE = Path.home() / "workspace/sovereign/code/MainActivity.kt"
EXPECT_BASE_SHA = "86b4a00b4de523781a134260712d8e785988756792683a43f5ab97a68ccb782e"

src = BASE.read_bytes()
sha = hashlib.sha256(src).hexdigest()
if sha != EXPECT_BASE_SHA:
    sys.exit(f"base hash mismatch: {sha} != Round 13 {EXPECT_BASE_SHA}")
text = src.decode("utf-8")

def swap(old: str, new: str, label: str) -> None:
    global text
    n = text.count(old)
    if n != 1:
        sys.exit(f"anchor {label!r} occurs {n} times (need 1)")
    text = text.replace(old, new)

# 1. getInstalledModules: engine-first merge + ownership registry.
old_gim = """suspend fun getInstalledModules(): List<Pair<String, Boolean>> {
    try {
        if (!RootShell.isRooted()) return emptyList()
        val listOutput = RootShell.execute("ls /data/adb/modules")
        if (listOutput.isBlank() || listOutput.startsWith("Error")) {
            return emptyList()
        }
        val names = listOutput.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val modules = mutableListOf<Pair<String, Boolean>>()
        for (name in names) {
            val checkOutput = RootShell.execute("test ! -f /data/adb/modules/$name/disable && echo enabled || echo disabled")
            val isEnabled = checkOutput.trim() == "enabled"
            modules.add(name to isEnabled)
        }
        return modules
    } catch (e: Exception) {
        return emptyList()
    }
}"""
new_gim = """// Round 14: ids owned by sovereignd's Module Engine on this device.
// Populated by getInstalledModules(); the Modules screens route
// toggles for these ids through the engine, never the flag files
// of a foreign tree.
val sovereignEngineModuleIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())

suspend fun getInstalledModules(): List<Pair<String, Boolean>> {
    try {
        if (!RootShell.isRooted()) return emptyList()
        val modules = mutableListOf<Pair<String, Boolean>>()
        // Module Engine first (SOVEREINED): the daemon ledger is the
        // truth for Sovereign's own modules. Foreign modules are
        // merged in below it — they keep working under their own
        // root and the engine never claims them.
        val engineModules = withContext(Dispatchers.IO) { ModuleEngine.list() }
        if (engineModules != null) {
            sovereignEngineModuleIds.clear()
            sovereignEngineModuleIds.addAll(engineModules.map { it.id })
            for (em in engineModules) {
                if (em.onDisk) modules.add(em.id to em.enabled)
            }
        }
        val listOutput = RootShell.execute("ls /data/adb/modules")
        if (listOutput.isBlank() || listOutput.startsWith("Error")) {
            return modules
        }
        val names = listOutput.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (name in names) {
            if (name in sovereignEngineModuleIds) continue
            val checkOutput = RootShell.execute("test ! -f /data/adb/modules/$name/disable && echo enabled || echo disabled")
            val isEnabled = checkOutput.trim() == "enabled"
            modules.add(name to isEnabled)
        }
        return modules
    } catch (e: Exception) {
        return emptyList()
    }
}"""
swap(old_gim, new_gim, "getInstalledModules")

# 2. module.prop detail read: engine tree first, foreign fallback.
swap(
    'val propText = RootShell.execute("cat /data/adb/modules/$id/module.prop")',
    """var propText = RootShell.execute("cat /data/misc/vold/sovereign/modules/$id/module.prop")
                        if (propText.isBlank() || propText.startsWith("Error")) {
                            propText = RootShell.execute("cat /data/adb/modules/$id/module.prop")
                        }""",
    "prop detail read",
)

# 3a. Standard Modules screen switch: engine route for engine ids.
old_switch = """                                            if (!checked) {
                                                RootShell.execute("touch /data/adb/modules/${mod.id}/disable")
                                                Toast.makeText(context, "${mod.name} disabled — reboot to apply", Toast.LENGTH_SHORT).show()
                                            } else {
                                                RootShell.execute("rm /data/adb/modules/${mod.id}/disable")
                                                Toast.makeText(context, "${mod.name} enabled — reboot to apply", Toast.LENGTH_SHORT).show()
                                            }"""
new_switch = """                                            if (mod.id in sovereignEngineModuleIds) {
                                                withContext(Dispatchers.IO) { ModuleEngine.setEnabled(mod.id, checked) }
                                                Toast.makeText(context, "${mod.name} ${if (checked) "enabled" else "disabled"} — reboot to apply", Toast.LENGTH_SHORT).show()
                                            } else if (!checked) {
                                                RootShell.execute("touch /data/adb/modules/${mod.id}/disable")
                                                Toast.makeText(context, "${mod.name} disabled — reboot to apply", Toast.LENGTH_SHORT).show()
                                            } else {
                                                RootShell.execute("rm /data/adb/modules/${mod.id}/disable")
                                                Toast.makeText(context, "${mod.name} enabled — reboot to apply", Toast.LENGTH_SHORT).show()
                                            }"""
swap(old_switch, new_switch, "standard switch")

# 3b. Second Modules screen row click: engine route for engine ids.
old_row = """                                    if (isEnabled) {
                                        RootShell.execute("touch /data/adb/modules/$name/disable")
                                        android.widget.Toast.makeText(context, "$name disabled — reboot to apply", android.widget.Toast.LENGTH_SHORT).show()
                                    } else {
                                        RootShell.execute("rm /data/adb/modules/$name/disable")
                                        android.widget.Toast.makeText(context, "$name enabled — reboot to apply", android.widget.Toast.LENGTH_SHORT).show()
                                    }"""
new_row = """                                    if (name in sovereignEngineModuleIds) {
                                        withContext(Dispatchers.IO) { ModuleEngine.setEnabled(name, !isEnabled) }
                                        android.widget.Toast.makeText(context, "$name ${if (isEnabled) "disabled" else "enabled"} — reboot to apply", android.widget.Toast.LENGTH_SHORT).show()
                                    } else if (isEnabled) {
                                        RootShell.execute("touch /data/adb/modules/$name/disable")
                                        android.widget.Toast.makeText(context, "$name disabled — reboot to apply", android.widget.Toast.LENGTH_SHORT).show()
                                    } else {
                                        RootShell.execute("rm /data/adb/modules/$name/disable")
                                        android.widget.Toast.makeText(context, "$name enabled — reboot to apply", android.widget.Toast.LENGTH_SHORT).show()
                                    }"""
swap(old_row, new_row, "second screen row toggle")

# 4. REMOVE: engine route for engine ids.
old_remove = """                                            RootShell.execute("touch /data/adb/modules/${mod.id}/remove")
                                            Toast.makeText(context, "${mod.name} marked for removal — reboot to apply", Toast.LENGTH_SHORT).show()"""
new_remove = """                                            if (mod.id in sovereignEngineModuleIds) {
                                                withContext(Dispatchers.IO) { ModuleEngine.markRemove(mod.id) }
                                            } else {
                                                RootShell.execute("touch /data/adb/modules/${mod.id}/remove")
                                            }
                                            Toast.makeText(context, "${mod.name} marked for removal — reboot to apply", Toast.LENGTH_SHORT).show()"""
swap(old_remove, new_remove, "remove button")

# 5. UPDATE: engine install on SOVEREINED, magisk only as foreign fallback.
old_update = """                                                        RootShell.execute("magisk --install-module ${res.file.absolutePath}")
                                                        Toast.makeText(context, "${mod.name} updated — reboot to activate", Toast.LENGTH_SHORT).show()"""
new_update = """                                                        if (withContext(Dispatchers.IO) { ModuleEngine.isAvailable() }) {
                                                            val installRes = ModuleEngine.installZip(context, res.file)
                                                            Toast.makeText(context, if (installRes == mod.id) "${mod.name} updated — reboot to activate" else installRes, Toast.LENGTH_LONG).show()
                                                        } else {
                                                            RootShell.execute("magisk --install-module ${res.file.absolutePath}")
                                                            Toast.makeText(context, "${mod.name} updated — reboot to activate", Toast.LENGTH_SHORT).show()
                                                        }"""
swap(old_update, new_update, "update button")

out = text.encode("utf-8")
BASE.write_bytes(out)
print(f"Round 14 MainActivity: {len(out)} bytes sha256={hashlib.sha256(out).hexdigest()}")

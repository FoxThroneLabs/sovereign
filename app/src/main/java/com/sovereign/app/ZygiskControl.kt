package com.sovereign.app

/**
 * ZygiskControl — read and switch on Zygisk, the capability the whole
 * module-injection path depends on.
 *
 * Zygisk is how code gets loaded into other processes (SystemUI included), so
 * Sovereign's own injected modules — the power-menu hook, and whatever follows —
 * can't load without it. It is part of the root the phone already runs, not a
 * separate app: Magisk ships it (just off by default), and ZygiskNext provides
 * it on KernelSU/APatch setups. Sovereign had no switch for it; this is that
 * switch.
 *
 * What this does NOT do: provide Zygisk itself. On a Magisk/ZygiskNext device it
 * turns on what's there. Making Sovereign supply Zygisk on a root that has none
 * is the separate, larger "bundle ZygiskNext" effort.
 *
 * Everything blocks on root — call off the main thread.
 */
object ZygiskControl {

    enum class State {
        NO_ROOT,        // nothing to toggle
        ON_BUILTIN,     // Magisk's own Zygisk, enabled
        ON_ZYGISKNEXT,  // ZygiskNext module present + enabled
        OFF,            // Magisk present, Zygisk off → the one-tap target
        UNKNOWN         // rooted but we can't read a Zygisk setting (e.g. Sovereign-only root)
    }

    data class Status(val state: State) {
        val on: Boolean get() = state == State.ON_BUILTIN || state == State.ON_ZYGISKNEXT
        val canEnable: Boolean get() = state == State.OFF
        val label: String
            get() = when (state) {
                State.NO_ROOT -> tr(R.string.zc_root_required)
                State.ON_BUILTIN -> tr(R.string.zc_on_magisk)
                State.ON_ZYGISKNEXT -> tr(R.string.zc_on_zygisknext)
                State.OFF -> tr(R.string.tw_off)
                State.UNKNOWN -> tr(R.string.zc_not_available_on_this_root)
            }
    }

    private val ZYGISKNEXT_DIRS = listOf(
        "/data/adb/modules/zygisksu",     // current ZygiskNext module id
        "/data/adb/modules/zygisknext",
        "/data/adb/modules/zygisk_next"
    )

    /** Read the current Zygisk state. Blocks; call on Dispatchers.IO. */
    suspend fun detect(): Status {
        if (!RootShell.isRooted()) return Status(State.NO_ROOT)

        // ZygiskNext (enabled module dir, no disable marker) wins the label.
        val znOn = ZYGISKNEXT_DIRS.any { dir ->
            RootShell.execute("test -d \"$dir\" && test ! -f \"$dir/disable\" && echo yes").contains("yes")
        }
        if (znOn) return Status(State.ON_ZYGISKNEXT)

        // Magisk's own setting. `magisk --sqlite` prints "value=1" / "value=0".
        val zy = RootShell.execute("magisk --sqlite \"SELECT value FROM settings WHERE key='zygisk'\"").trim()
        return when {
            zy.contains("value=1") -> Status(State.ON_BUILTIN)
            zy.contains("value=0") -> Status(State.OFF)
            // Magisk present but no row yet = default-off on modern Magisk.
            isMagiskPresent() -> Status(State.OFF)
            else -> Status(State.UNKNOWN)
        }
    }

    /**
     * Turn Magisk's built-in Zygisk on. Writes the setting Magisk reads at boot;
     * it takes effect after a reboot. Returns true if the setting now reads on.
     * (ZygiskNext is a flashed module, not a setting — nothing to toggle here.)
     */
    suspend fun enableBuiltin(): Boolean {
        if (!RootShell.isRooted()) return false
        RootShell.execute("magisk --sqlite \"REPLACE INTO settings (key,value) VALUES('zygisk',1)\"")
        val check = RootShell.execute("magisk --sqlite \"SELECT value FROM settings WHERE key='zygisk'\"")
        return check.contains("value=1") || check.trim() == "1"
    }

    private suspend fun isMagiskPresent(): Boolean =
        RootShell.execute("command -v magisk >/dev/null 2>&1 && echo yes").contains("yes")
}

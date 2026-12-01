package com.sovereign.app

/**
 * SovereignPayload — the ramdisk payload layout for Sovereign's boot patcher,
 * and the single source of truth for where Alpha Core lives on a device.
 *
 * THE LAYOUT (standalone form, injected by [BootImagePatcher]):
 *   overlay.d/sbin/sovereignd   the Alpha Core daemon binary (0755)
 *   overlay.d/sovereign.rc     init service definition that starts it
 *
 * WHY overlay.d: it is the established convention for files a root boot merges
 * into the ramdisk root. The same payload map therefore works in both worlds:
 *   - under a host that implements overlay.d (Magisk-patched boots), and
 *   - under Sovereign's own init, when the standalone phase lands.
 * The daemon binary lands at /sbin/sovereignd in the live ramdisk either way.
 *
 * WHAT IS *NOT* IN THIS FILE: the daemon binary itself. sovereignd is the Rust
 * program specified in the Alpha Core daemon design doc (one original binary,
 * Unix-socket control channel, per-install token auth, allow-listed protocol).
 * Until that binary exists, [buildPatchOptions] refuses to build a payload —
 * a payload without its daemon would be a costume, not a root solution.
 *
 * DEVICE-SIDE CONSTANTS below mirror the design doc: the daemon's state lives
 * in /data/adb/sovereign (root-only), its control socket is created by the
 * daemon at /dev/socket/sovereignd (Android's socket namespace), and the
 * per-install auth token is generated on-device at first boot by the module's
 * service script — never shipped inside an image or an APK.
 */
object SovereignPayload {

    /** Ramdisk-relative path the daemon binary is injected to. */
    const val DAEMON_RAMDISK_PATH = "overlay.d/sbin/sovereignd"

    /** Ramdisk-relative path of the init service definition. */
    const val RC_RAMDISK_PATH = "overlay.d/sovereign.rc"

    /** Ramdisk-relative path of the sovereign mark file. */
    const val MARK_RAMDISK_PATH = "overlay.d/sovereign.mark"

    /** The mark file text injected into overlay.d. */
    const val MARK_TEXT = "Judged worthy — patched by Sovereign."

    /** Where the daemon binary lands in the live ramdisk. */
    const val DAEMON_LIVE_PATH = "/sbin/sovereignd"

    /** Root-only state directory on the device (design doc: 0700, root:root). */
    const val STATE_DIR = "/data/adb/sovereign"

    /** Control socket the daemon creates; the app connects here. */
    const val SOCKET_NAME = "sovereignd"

    /** Per-install auth token file (generated on-device, mode 0600). */
    const val TOKEN_PATH = "/data/adb/sovereign/token"

    /** Boot-attempt counter used by Rescue Guard (written by module scripts). */
    const val BOOT_ATTEMPTS_PATH = "/data/adb/sovereign/boot_attempts"

    /** Set by the module scripts when repeated boot failures are detected. */
    const val DEGRADED_FLAG_PATH = "/data/adb/sovereign/degraded"

    /**
     * The init service definition injected next to the daemon.
     *
     * Notes for future maintainers:
     * - `disabled` + explicit `start` on post-fs-data: the daemon must not race
     *   first-stage init; it starts once /data is mounted, per the design doc.
     * - No seclabel is pinned here on purpose: the SELinux label for sovereignd
     *   is a standalone-phase decision (sepolicy is tested per-OEM before the
     *   standalone image ships). Under a Magisk host the daemon inherits the
     *   host's module-service context instead.
     */
    val INIT_RC: String = """
        # Sovereign payload — Alpha Core daemon service (standalone layout)
        on post-fs-data
            mkdir /data/adb/sovereign 0700 root root
            start sovereignd

        service sovereignd /sbin/sovereignd
            class main
            user root
            group root
            disabled
            onrestart restart sovereignd
    """.trimIndent()

    /**
     * Builds the [BootImagePatcher.PatchOptions] that inject the full payload.
     *
     * @param daemonBinary the compiled sovereignd binary (aarch64). Must be the
     *   real daemon — this function exists to wire a finished binary into an
     *   image, and it refuses an empty one.
     * @param extraFiles additional ramdisk files to inject alongside the payload.
     */
    fun buildPatchOptions(
        daemonBinary: ByteArray,
        extraFiles: Map<String, ByteArray> = emptyMap()
    ): BootImagePatcher.PatchOptions {
        require(daemonBinary.isNotEmpty()) {
            "Refusing to build a payload without the sovereignd binary. " +
                    "The daemon is a separate build (Rust, per the Alpha Core design doc)."
        }
        val files = LinkedHashMap<String, ByteArray>()
        files[DAEMON_RAMDISK_PATH] = daemonBinary
        files[RC_RAMDISK_PATH] = INIT_RC.toByteArray(Charsets.US_ASCII)
        files[MARK_RAMDISK_PATH] = MARK_TEXT.toByteArray(Charsets.UTF_8)
        files.putAll(extraFiles)
        val modes = mapOf(
            DAEMON_RAMDISK_PATH to 0x81ED, // 0100755
            RC_RAMDISK_PATH to 0x81A4,     // 0100644
            MARK_RAMDISK_PATH to 0x81A4    // 0100644
        )
        return BootImagePatcher.PatchOptions(
            filesToInject = files,
            fileModes = modes,
            maxOutputSize = 8_388_608
        )
    }

    /**
     * Layout-only options: injects just the service definition and NO binary.
     * Useful for parser/patcher integration tests in the app (the resulting
     * image is a layout rehearsal, not a root solution — nothing on the device
     * will act on the .rc in this state, and this function is named so that
     * fact can't be missed at a call site).
     */
    fun buildLayoutRehearsalOptions(): BootImagePatcher.PatchOptions {
        return BootImagePatcher.PatchOptions(
            filesToInject = mapOf(
                RC_RAMDISK_PATH to INIT_RC.toByteArray(Charsets.US_ASCII),
                MARK_RAMDISK_PATH to MARK_TEXT.toByteArray(Charsets.UTF_8)
            ),
            fileModes = mapOf(
                RC_RAMDISK_PATH to 0x81A4,
                MARK_RAMDISK_PATH to 0x81A4
            )
        )
    }
}

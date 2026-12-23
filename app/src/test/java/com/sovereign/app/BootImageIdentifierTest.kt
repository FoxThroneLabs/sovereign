package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the pure, offline detection logic of [BootImageIdentifier]: parsing
 * build.prop text, naming the ROM from signature props, stock classification by
 * fingerprint, and the device-mismatch safety check. The image-parsing path
 * (header/ramdisk/CPIO) is exercised by the real patcher's own tests; here we
 * pin the identity logic that decides what the user is told before they flash.
 */
class BootImageIdentifierTest {

    private fun props(text: String): Map<String, String> {
        val m = linkedMapOf<String, String>()
        BootImageIdentifier.parseProps(text, m)
        return m
    }

    @Test fun parseProps_ignoresCommentsAndKeepsFirstValue() {
        val m = props(
            """
            # a comment
            ro.product.device=panther

            ro.product.device=shouldNotOverride
            ro.build.version.release=14
            malformed line without equals
            =noKey
            """.trimIndent()
        )
        assertEquals("panther", m["ro.product.device"])
        assertEquals("14", m["ro.build.version.release"])
        assertNull(m[""])
    }

    @Test fun detectRom_lineage() {
        val (name, version) = BootImageIdentifier.detectRom(
            mapOf("ro.lineage.version" to "21.0-20240301", "ro.product.device" to "panther"),
            fingerprint = ""
        )
        assertEquals("LineageOS", name)
        assertEquals("21.0-20240301", version)
    }

    @Test fun detectRom_crdroid() {
        val (name, _) = BootImageIdentifier.detectRom(
            mapOf("ro.crdroid.version" to "10.0"), fingerprint = ""
        )
        assertEquals("crDroid", name)
    }

    @Test fun detectRom_googleStockByFingerprint() {
        val (name, version) = BootImageIdentifier.detectRom(
            mapOf("ro.build.display.id" to "UP1A.231005.007"),
            fingerprint = "google/panther/panther:14/UP1A.231005.007/11once:user/release-keys"
        )
        assertEquals("Google (stock)", name)
        assertEquals("UP1A.231005.007", version)
    }

    @Test fun detectRom_unknownWhenNothingPresent() {
        val (name, _) = BootImageIdentifier.detectRom(emptyMap(), fingerprint = "")
        assertEquals("Unknown", name)
    }

    @Test fun detectRom_customMarkerWithoutNamedSignature() {
        val (name, version) = BootImageIdentifier.detectRom(
            mapOf("ro.modversion" to "SomeAOSP-1.2"), fingerprint = ""
        )
        assertEquals("Custom ROM", name)
        assertEquals("SomeAOSP-1.2", version)
    }

    @Test fun mismatch_silentWhenImageDeviceUnknown() {
        val id = identityWithDevice("")
        assertNull(BootImageIdentifier.deviceMismatchWarning(id, "panther", "panther"))
    }

    @Test fun mismatch_nullWhenDeviceMatches() {
        val id = identityWithDevice("panther")
        assertNull(BootImageIdentifier.deviceMismatchWarning(id, "panther", "panther"))
        // also matches on product when device field differs from Build.DEVICE
        assertNull(BootImageIdentifier.deviceMismatchWarning(id, "somethingElse", "panther"))
    }

    @Test fun mismatch_warnsWhenDeviceDiffers() {
        val id = identityWithDevice("cheetah")
        val warn = BootImageIdentifier.deviceMismatchWarning(id, "panther", "panther")
        assertNotNull(warn)
        assertTrue(warn!!.contains("cheetah"))
        assertTrue(warn.contains("panther"))
    }

    private fun identityWithDevice(device: String) = BootImageIdentifier.Identity(
        ok = true, imageType = "init_boot", headerVersion = 4, ramdiskFormat = "LZ4_LEGACY",
        androidVersion = "14", securityPatch = "2024-03", manufacturer = "Google",
        model = "Pixel 7", device = device, fingerprint = "", romName = "Google (stock)",
        romVersion = "", confidence = BootImageIdentifier.Confidence.MEDIUM,
        props = emptyMap(), notes = emptyList()
    )
}

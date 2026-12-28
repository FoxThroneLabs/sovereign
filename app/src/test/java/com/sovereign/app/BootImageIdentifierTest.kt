package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Covers the pure, offline detection logic of [BootImageIdentifier]: parsing
 * build.prop text, naming the ROM from signature props, stock classification by
 * fingerprint, and the device-mismatch safety check. The image-parsing path
 * (header/ramdisk/CPIO) is exercised by the real patcher's own tests; here we
 * pin the identity logic that decides what the user is told before they flash.
 */
class BootImageIdentifierTest {

    @get:Rule val texts = EnglishTexts()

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

    // Props read from a Pixel 7 running AuroraOSP (built on LineageOS).
    private val auroraProps = mapOf(
        "ro.aurora.chipset" to "Tensor G2",
        "ro.aurora.maintainer" to "Niv",
        "ro.build.display.id" to "CP3A.261005.005",
        "ro.lineage.build.version" to "1.1",
        "ro.lineage.display.version" to "1-20261208-OFFICIAL-GMS-panther",
        "ro.lineage.version" to "1.1-20261208-OFFICIAL-GMS-panther",
    )

    @Test fun detectRom_auroraIsNotLabelledLineage() {
        val (name, version) = BootImageIdentifier.detectRom(auroraProps, fingerprint = "")
        assertEquals("AuroraOSP", name)
        assertEquals("1.1", version)
    }

    @Test fun romDetect_auroraReportsBaseAndMaintainer() {
        val rom = RomDetect.detect(auroraProps)!!
        assertEquals("AuroraOSP", rom.name)
        assertEquals("LineageOS", rom.basedOn)
        assertEquals("Niv", rom.maintainer)
    }

    @Test fun romDetect_crdroidOnLineage() {
        val rom = RomDetect.detect(mapOf(
            "ro.lineage.version" to "22.1-20260101-UNOFFICIAL-panther",
            "ro.crdroid.version" to "11.2",
        ))!!
        assertEquals("crDroid", rom.name)
        assertEquals("11.2", rom.version)
        assertEquals("LineageOS", rom.basedOn)
    }

    @Test fun romDetect_eosOnLineage() {
        val rom = RomDetect.detect(mapOf(
            "ro.lineage.version" to "21.0",
            "ro.lineage.releasetype.eos" to "community",
        ))!!
        assertEquals("/e/OS", rom.name)
    }

    @Test fun romDetect_plainLineageHasNoBase() {
        val rom = RomDetect.detect(mapOf("ro.lineage.version" to "22.1"))!!
        assertEquals("LineageOS", rom.name)
        assertEquals(null, rom.basedOn)
    }

    @Test fun romDetect_stockIsNull() {
        assertEquals(null, RomDetect.detect(mapOf("ro.build.display.id" to "CP3A.261005.005")))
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

    @Test fun deviceFromFingerprint_readsThirdPart() {
        assertEquals("panther", BootImageIdentifier.deviceFromFingerprint(
            "google/panther/panther:17/CP3A.261005.002.A1/16269273:user/release-keys"))
        assertEquals("tokay", BootImageIdentifier.deviceFromFingerprint(
            "google/tokay/tokay:16/BP2A.250605.031/13578001:user/release-keys"))
        assertEquals("", BootImageIdentifier.deviceFromFingerprint("garbage"))
    }

    @Test fun kernelVersion_isReadFromTheBanner() {
        assertEquals("6.1.162-android14-11-g2728c769a566-ab16965227",
            BootImageIdentifier.kernelVersionIn("Linux version 6.1.162-android14-11-g2728c769a566-ab16965227 (build-user@build-host) #1"))
        assertEquals("", BootImageIdentifier.kernelVersionIn("no banner here"))
    }

    @Test fun buildDifference_nullWhenSameBuild() {
        val id = identityWithDevice("panther").copy(androidVersion = "17", securityPatch = "2026-11")
        assertNull(BootImageIdentifier.buildDifference(id, "17", "2026-11-01", "Linux version 6.1.162-x"))
    }

    @Test fun buildDifference_catchesPatchAndKernel() {
        val id = identityWithDevice("panther").copy(androidVersion = "17", securityPatch = "2026-10", kernelVersion = "6.1.150-a")
        val d = BootImageIdentifier.buildDifference(id, "17", "2026-11-05", "Linux version 6.1.162-b (x)")
        assertNotNull(d)
        assertTrue(d!!.contains("2026-10 / 2026-11"))
        assertTrue(d.contains("kernel 6.1.150-a / 6.1.162-b"))
    }

    @Test fun buildDifference_catchesAndroidVersion() {
        val id = identityWithDevice("panther").copy(androidVersion = "16", securityPatch = "")
        assertNotNull(BootImageIdentifier.buildDifference(id, "17", "", ""))
    }

    @Test fun identifiesPhone_byDeviceOrExactKernel() {
        val named = identityWithDevice("panther")
        assertTrue(BootImageIdentifier.identifiesPhone(named, ""))
        val anon = identityWithDevice("").copy(kernelVersion = "6.1.162-android14-11-gabc-ab1")
        assertTrue(BootImageIdentifier.identifiesPhone(anon, "Linux version 6.1.162-android14-11-gabc-ab1 (x)"))
        org.junit.Assert.assertFalse(BootImageIdentifier.identifiesPhone(anon, "Linux version 6.1.162-android14-11-gdef-ab2 (x)"))
        org.junit.Assert.assertFalse(BootImageIdentifier.identifiesPhone(identityWithDevice(""), "Linux version 6.1.1 (x)"))
    }

    private fun identityWithDevice(device: String) = BootImageIdentifier.Identity(
        ok = true, imageType = "init_boot", headerVersion = 4, ramdiskFormat = "LZ4_LEGACY",
        androidVersion = "14", securityPatch = "2024-03", manufacturer = "Google",
        model = "Pixel 7", device = device, fingerprint = "", romName = "Google (stock)",
        romVersion = "", confidence = BootImageIdentifier.Confidence.MEDIUM,
        props = emptyMap(), notes = emptyList()
    )
}

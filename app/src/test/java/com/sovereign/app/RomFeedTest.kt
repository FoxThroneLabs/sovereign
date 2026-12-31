package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RomFeedTest {

    // AuroraOSP's real feed for panther (2026-12-24), trimmed.
    private val aurora = """
        [ { "date": "2026-12-08", "datetime": 1796731497, "device": "panther",
            "files": [ { "datetime": 1796731497,
              "filename": "auroraOS-1.1-20261208-OFFICIAL-GMS-panther.zip",
              "os_patch_level": "2026-11-01",
              "ota_property_files": "payload_metadata.bin:4824:233043,payload.bin:4824:3803560853,payload_properties.txt:3803565735:156,metadata:69:675",
              "sha256": "7d4343d68664be14e312e0e35ef7ea78188bd34f607250c7bf38892d8fdd577c",
              "size": 3803569051, "type": "package",
              "url": "https://dl.auroraosp.fyi/panther/auroraOS-1.1-20261208-OFFICIAL-GMS-panther.zip" } ],
            "is_incremental": false, "source_incremental": "", "type": "OFFICIAL",
            "version": "1.1", "maintainer": "Niv" } ]
    """.trimIndent()

    @Test fun parsesAuroraFeed() {
        val b = RomFeed.parse(aurora).single()
        assertEquals("auroraOS-1.1-20261208-OFFICIAL-GMS-panther.zip", b.fileName)
        assertEquals(1796731497L, b.datetime)
        assertEquals("1.1", b.version)
        assertEquals(3803569051L, b.size)
        assertEquals("2026-11-01", b.osPatchLevel)
        assertFalse(b.isIncremental)
        assertEquals(4824L to 3803560853L, b.zipEntries["payload.bin"])
        assertEquals(3803565735L to 156L, b.zipEntries["payload_properties.txt"])
    }

    @Test fun parsesLineageShapeNewestFirst() {
        val json = """{"response":[
            {"datetime":100,"filename":"lineage-22.1-a.zip","size":5,"url":"https://x/a.zip","version":"22.1"},
            {"datetime":200,"filename":"lineage-22.1-b.zip","size":6,"url":"https://x/b.zip","version":"22.1"}]}"""
        val list = RomFeed.parse(json)
        assertEquals(listOf("lineage-22.1-b.zip", "lineage-22.1-a.zip"), list.map { it.fileName })
        assertTrue(list.all { it.zipEntries.isEmpty() })
    }

    @Test fun skipsNonHttpsAndNonPackageFiles() {
        val json = """[{"datetime":1,"version":"1","files":[
            {"filename":"a.zip","url":"http://plain/a.zip","type":"package"},
            {"filename":"boot.img","url":"https://x/boot.img","type":"boot"},
            {"filename":"b.zip","url":"https://x/b.zip"}]}]"""
        assertEquals(listOf("b.zip"), RomFeed.parse(json).map { it.fileName })
    }

    @Test fun propertyFilesIgnoreJunk() {
        val m = RomFeed.parsePropertyFiles("payload.bin:1:2,broken,x:y:z, metadata:3:4")
        assertEquals(mapOf("payload.bin" to (1L to 2L), "metadata" to (3L to 4L)), m)
    }

    @Test fun parse_crdroidEvolutionShape_downloadAndTimestamp() {
        val json = """{"response":[{"filename":"crDroidAndroid-17.0-20261127-panther-v13.1.zip",
            "download":"https://sourceforge.net/projects/crdroid/files/panther/13.x/crDroidAndroid-17.0-20261127-panther-v13.1.zip/download",
            "timestamp":1795798497,"sha256":"21c957220aad64931e544dac144f24f8cc7e94094bd47f8efa79c1498d692f47",
            "size":1910248290,"version":"13.1","os_patch_level":"2026-11-01","os_sdk_level":37}]}"""
        val b = RomFeed.parse(json, sdk = 37).single()
        assertEquals("crDroidAndroid-17.0-20261127-panther-v13.1.zip", b.fileName)
        assertTrue(b.url.startsWith("https://sourceforge.net/"))
        assertEquals(1795798497L, b.datetime)
        assertEquals("13.1", b.version)
        assertEquals("2026-11-01", b.osPatchLevel)
    }

    @Test fun parse_skipsBuildsForAnotherAndroidVersion() {
        val json = """{"response":[
            {"filename":"e-4.5.2-a15-official-panther.zip","url":"https://ota.ecloud.global/a15.zip","timestamp":1797446677,"api_level":"35","changes":"Fixes"},
            {"filename":"e-4.5.1-a16-official-panther.zip","url":"https://ota.ecloud.global/a16.zip","timestamp":1795000000,"api_level":"36","changes":"Android 16 notes"}]}"""
        val b = RomFeed.parse(json, sdk = 36).single()
        assertEquals("e-4.5.1-a16-official-panther.zip", b.fileName)
        assertEquals("Android 16 notes", b.changes)
        assertEquals(2, RomFeed.parse(json).size)   // no filter without a known SDK
    }

    // RisingOS 9 on panther: props and feed as read on 2026-12-31.
    private val rising = mapOf(
        "ro.lineage.version" to "RisingOS-9-261114-1219-GAPPS-OFFICIAL-panther", "ro.rising.version" to "9",
        "ro.rising.packagetype" to "GAPPS", "ro.product.device" to "panther")

    @Test fun rising_isNamedAndGetsTheFeedOfItsFlavour() {
        val rom = RomDetect.detect(rising)!!
        assertEquals("RisingOS", rom.name)
        assertEquals("9", rom.version)
        assertEquals("https://raw.githubusercontent.com/RisingOS-Revived/official_devices/fifteen/OTA/device/GAPPS/panther.json",
            RomFeed.fill(RomFeed.knownFeed("RisingOS"), rising, 37, true))
        // Without the flavour: no feed rather than the wrong one.
        assertEquals(null, RomFeed.fill(RomFeed.knownFeed("RisingOS"), rising - "ro.rising.packagetype", 37, true))
        // Builds that only carry the longer names are still RisingOS.
        assertEquals("RisingOS", RomDetect.detect(mapOf("ro.rising.display.version" to "9-GAPPS-OFFICIAL-panther"))!!.name)
    }

    @Test fun rising_parsesItsFeed() {
        val json = """{"response":[{"maintainer":"X","device":"panther",
            "filename":"RisingOS-9-261114-1225-GAPPS-OFFICIAL-panther-ota.zip",
            "download":"https://sourceforge.net/projects/risingos-revived/files/9.x/GAPPS/panther/RisingOS-9-261114-1225-GAPPS-OFFICIAL-panther-ota.zip/download",
            "timestamp":1794676745,"md5":"2b4ef60c46a641c30315ffd95885208a",
            "sha256":"21f0608d04e58673224d2d71b90f08c6e17a87aed07577eba1fc48ccd72751c4","size":3631057980,"version":"9"}]}"""
        val b = RomFeed.parse(json, sdk = 37).single()
        assertEquals("RisingOS-9-261114-1225-GAPPS-OFFICIAL-panther-ota.zip", b.fileName)
        assertEquals(1794676745L, b.datetime)
        assertEquals(3631057980L, b.size)
    }
}

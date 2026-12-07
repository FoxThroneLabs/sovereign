package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every Vault file stays out of Android backup and device transfer,
 * on both the Android 12+ rules and the Android 11-and-older rules.
 * Unit tests run with the app module as the working directory.
 */
class BackupRulesTest {

    private fun parse(name: String): Element {
        val file = File("src/main/res/xml/$name")
        assertTrue("missing ${file.path}", file.isFile)
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
    }

    /** The file-domain paths excluded directly under [parent]. */
    private fun excludedFiles(parent: Element): Set<String> {
        val out = mutableSetOf<String>()
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i) as? Element ?: continue
            if (n.tagName == "exclude" && n.getAttribute("domain") == "file") {
                out.add(n.getAttribute("path"))
            }
        }
        return out
    }

    private fun section(root: Element, tag: String): Element {
        val list = root.getElementsByTagName(tag)
        assertEquals("expected one <$tag>", 1, list.length)
        return list.item(0) as Element
    }

    @Test
    fun androidLegacyBackupExcludesEveryVaultFile() {
        val root = parse("backup_rules.xml")
        assertEquals("full-backup-content", root.tagName)
        val excluded = excludedFiles(root)
        for (name in VaultFiles.ALL) {
            assertTrue("backup_rules.xml must exclude $name", name in excluded)
        }
    }

    @Test
    fun cloudBackupAndDeviceTransferExcludeEveryVaultFile() {
        val root = parse("data_extraction_rules.xml")
        assertEquals("data-extraction-rules", root.tagName)
        for (tag in listOf("cloud-backup", "device-transfer")) {
            val excluded = excludedFiles(section(root, tag))
            for (name in VaultFiles.ALL) {
                assertTrue("<$tag> must exclude $name", name in excluded)
            }
        }
    }

    @Test
    fun manifestPointsAtTheseRuleFiles() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
        assertTrue(manifest.contains("android:fullBackupContent=\"@xml/backup_rules\""))
    }
}

package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ModuleInstallGateTest {

    private val verified = ModuleSigning.State.VERIFIED
    private val mismatch = ModuleSigning.State.MISMATCH
    private val unsigned = ModuleSigning.State.UNSIGNED
    private val unverified = ModuleSigning.State.SIGNED_UNVERIFIED

    // --- Catalog source -------------------------------------------------

    @Test
    fun catalogVerifiedAllows() {
        assertEquals(
            ModuleInstallGate.Decision.Allow,
            ModuleInstallGate.decide(ModuleInstallGate.Source.CATALOG, verified, revoked = false)
        )
    }

    @Test
    fun catalogMismatchBlocks() {
        val d = ModuleInstallGate.decide(ModuleInstallGate.Source.CATALOG, mismatch, revoked = false)
        assertTrue(d is ModuleInstallGate.Decision.Block)
        assertEquals(ModuleInstallGate.BLOCK_MISMATCH, (d as ModuleInstallGate.Decision.Block).reason)
    }

    @Test
    fun catalogUnsignedBlocks() {
        val d = ModuleInstallGate.decide(ModuleInstallGate.Source.CATALOG, unsigned, revoked = false)
        assertTrue(d is ModuleInstallGate.Decision.Block)
        assertEquals(
            ModuleInstallGate.BLOCK_CATALOG_UNVERIFIED,
            (d as ModuleInstallGate.Decision.Block).reason
        )
    }

    @Test
    fun catalogUnverifiableBlocks() {
        val d = ModuleInstallGate.decide(ModuleInstallGate.Source.CATALOG, unverified, revoked = false)
        assertTrue(d is ModuleInstallGate.Decision.Block)
    }

    @Test
    fun catalogRevokedBlocksEvenWhenVerified() {
        val d = ModuleInstallGate.decide(ModuleInstallGate.Source.CATALOG, verified, revoked = true)
        assertTrue(d is ModuleInstallGate.Decision.Block)
        assertEquals(ModuleInstallGate.BLOCK_REVOKED, (d as ModuleInstallGate.Decision.Block).reason)
    }

    // --- Local source ---------------------------------------------------

    @Test
    fun localVerifiedAllows() {
        assertEquals(
            ModuleInstallGate.Decision.Allow,
            ModuleInstallGate.decide(ModuleInstallGate.Source.LOCAL, verified, revoked = false)
        )
    }

    @Test
    fun localUnsignedNeedsConfirmation() {
        assertEquals(
            ModuleInstallGate.Decision.NeedsConfirmation,
            ModuleInstallGate.decide(ModuleInstallGate.Source.LOCAL, unsigned, revoked = false)
        )
    }

    @Test
    fun localUnverifiableNeedsConfirmation() {
        assertEquals(
            ModuleInstallGate.Decision.NeedsConfirmation,
            ModuleInstallGate.decide(ModuleInstallGate.Source.LOCAL, unverified, revoked = false)
        )
    }

    @Test
    fun localMismatchBlocksWithoutConfirmation() {
        val d = ModuleInstallGate.decide(ModuleInstallGate.Source.LOCAL, mismatch, revoked = false)
        assertTrue(d is ModuleInstallGate.Decision.Block)
        assertEquals(ModuleInstallGate.BLOCK_MISMATCH, (d as ModuleInstallGate.Decision.Block).reason)
    }

    @Test
    fun localRevokedBlocksEvenWhenUnsigned() {
        // Revocation outranks the confirmation path: a kill-listed
        // release can't be confirmed through.
        val d = ModuleInstallGate.decide(ModuleInstallGate.Source.LOCAL, unsigned, revoked = true)
        assertTrue(d is ModuleInstallGate.Decision.Block)
        assertEquals(ModuleInstallGate.BLOCK_REVOKED, (d as ModuleInstallGate.Decision.Block).reason)
    }

    @Test
    fun revocationOutranksMismatch() {
        val d = ModuleInstallGate.decide(ModuleInstallGate.Source.LOCAL, mismatch, revoked = true)
        assertTrue(d is ModuleInstallGate.Decision.Block)
        assertEquals(ModuleInstallGate.BLOCK_REVOKED, (d as ModuleInstallGate.Decision.Block).reason)
    }

    // --- a module's own update address ------------------------------------

    private val info = ModuleSigning.Info("SHA256withRSA", "AAAA", ModuleSigning.PINNED_FINGERPRINT)
    private val none = ModuleRevocation.Status(emptyList(), ModuleRevocation.Source.LIVE)

    private fun revoked(version: Long) = ModuleRevocation.Status(
        listOf(ModuleRevocation.Entry("mod", version, "bad", "2026-12-27")), ModuleRevocation.Source.LIVE
    )

    private fun update(zipVersion: Long, announced: Long, sig: ModuleSigning.Info?, rev: ModuleRevocation.Status) =
        ModuleInstallGate.decideForZip("mod", zipVersion, announced, "zip".toByteArray(), sig, rev)

    @Test
    fun updateOfAnUnsignedModuleAsksFirst() {
        assertEquals(ModuleInstallGate.Decision.NeedsConfirmation, update(5, 5, null, none))
    }

    @Test
    fun updateThatFailsTheCatalogSignatureIsBlocked() {
        assertEquals(ModuleInstallGate.Decision.Block(ModuleInstallGate.BLOCK_MISMATCH), update(5, 5, info, none))
    }

    @Test
    fun revokedUpdateIsBlockedWhateverVersionItClaims() {
        val blocked = ModuleInstallGate.Decision.Block(ModuleInstallGate.BLOCK_REVOKED)
        assertEquals(blocked, update(5, 5, null, revoked(5)))
        assertEquals(blocked, update(6, 5, null, revoked(5)))
        assertEquals(blocked, update(5, 6, null, revoked(5)))
    }

    // --- readModuleProp ---------------------------------------------------

    private fun zipWith(entries: Map<String, String>): File {
        val file = File.createTempFile("gate-test", ".zip")
        file.deleteOnExit()
        ZipOutputStream(file.outputStream()).use { out ->
            for ((name, content) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(content.toByteArray())
                out.closeEntry()
            }
        }
        return file
    }

    @Test
    fun readsTopLevelModuleProp() {
        val zip = zipWith(
            mapOf(
                "module.prop" to "id=demo_module\nname=Demo\nversionCode=42\n",
                "service.sh" to "#!/system/bin/sh\n"
            )
        )
        val prop = ModuleInstallGate.readModuleProp(zip)
        assertEquals("demo_module", prop?.get("id"))
        assertEquals("42", prop?.get("versionCode"))
    }

    @Test
    fun readsWrappedModuleProp() {
        val zip = zipWith(
            mapOf("wrapper/module.prop" to "id=wrapped_module\nversionCode=7\n")
        )
        val prop = ModuleInstallGate.readModuleProp(zip)
        assertEquals("wrapped_module", prop?.get("id"))
        assertEquals("7", prop?.get("versionCode"))
    }

    @Test
    fun missingModulePropIsNull() {
        val zip = zipWith(mapOf("service.sh" to "echo hi\n"))
        assertNull(ModuleInstallGate.readModuleProp(zip))
    }

    @Test
    fun unreadableFileIsNull() {
        assertNull(ModuleInstallGate.readModuleProp(File("/nonexistent/nope.zip")))
    }
}

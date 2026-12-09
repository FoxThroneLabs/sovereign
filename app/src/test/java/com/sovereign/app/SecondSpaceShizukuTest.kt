package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Shizuku lane's pure rules: which listed user is the managed
 * profile (never the owner, never the Root Second Space's user),
 * and how pm's answers are read. The shell calls themselves need a
 * device; these rules are the part that must never guess wrong.
 */
class SecondSpaceShizukuTest {

    private val ownerOnly = """
        Users:
        	UserInfo{0:Nathanael:4c13} running
    """.trimIndent()

    private val ownerAndProfile = """
        Users:
        	UserInfo{0:Nathanael:4c13} running
        	UserInfo{10:Second Space:1030} running
    """.trimIndent()

    private val allThree = """
        Users:
        	UserInfo{0:Nathanael:4c13} running
        	UserInfo{10:Second Space:1030} running
        	UserInfo{11:SovereignSpace:410}
    """.trimIndent()

    @Test
    fun parseUsersReadsIdsNamesAndHexFlags() {
        val users = SecondSpaceShizuku.parseUsers(allThree)
        assertEquals(3, users.size)
        assertEquals(10, users[1].id)
        assertEquals("Second Space", users[1].name)
        assertEquals(0x1030, users[1].flags)
        assertEquals("SovereignSpace", users[2].name)
    }

    @Test
    fun resolveFindsTheManagedProfile() {
        val id = SecondSpaceShizuku.resolveProfileUserId(
            SecondSpaceShizuku.parseUsers(ownerAndProfile)
        )
        assertEquals(10, id)
    }

    @Test
    fun resolvePrefersTheProfileFlagOverTheRootSpace() {
        // Both spaces exist: the managed-profile flag (0x10 in 1030)
        // picks the profile; the root space's user (410) has no flag.
        val id = SecondSpaceShizuku.resolveProfileUserId(
            SecondSpaceShizuku.parseUsers(allThree)
        )
        assertEquals(10, id)
    }

    @Test
    fun resolveNeverReturnsTheRootSpaceUser() {
        // Even a crafted listing where the root space's user somehow
        // carries the profile flag must not resolve to it.
        val crafted = """
            Users:
            	UserInfo{0:Nathanael:4c13} running
            	UserInfo{11:SovereignSpace:1030}
        """.trimIndent()
        assertNull(
            SecondSpaceShizuku.resolveProfileUserId(
                SecondSpaceShizuku.parseUsers(crafted)
            )
        )
    }

    @Test
    fun resolveIsNullWhenOnlyTheOwnerExists() {
        assertNull(
            SecondSpaceShizuku.resolveProfileUserId(
                SecondSpaceShizuku.parseUsers(ownerOnly)
            )
        )
    }

    @Test
    fun resolveFallsBackToASingleCandidate() {
        // No profile flag anywhere (older build's listing shape): one
        // non-owner, non-root-space candidate is unambiguous.
        val text = """
            Users:
            	UserInfo{0:Nathanael:4c13} running
            	UserInfo{12:Work Profile:400}
        """.trimIndent()
        assertEquals(
            12,
            SecondSpaceShizuku.resolveProfileUserId(
                SecondSpaceShizuku.parseUsers(text)
            )
        )
    }

    @Test
    fun resolveRefusesToGuessBetweenTwoCandidates() {
        val text = """
            Users:
            	UserInfo{0:Nathanael:4c13} running
            	UserInfo{12:Work Profile:400}
            	UserInfo{13:Other:400}
        """.trimIndent()
        assertNull(
            SecondSpaceShizuku.resolveProfileUserId(
                SecondSpaceShizuku.parseUsers(text)
            )
        )
    }

    @Test
    fun parsePackageListStripsPrefixesAndDropsJunk() {
        val out = """
            package:com.android.vending
            package:com.google.android.contacts
            not a package line
            package:
        """.trimIndent()
        assertEquals(
            setOf("com.android.vending", "com.google.android.contacts"),
            SecondSpaceShizuku.parsePackageList(out)
        )
    }

    @Test
    fun cloneVerdictReadsPmOutput() {
        assertNull(SecondSpaceShizuku.cloneError("Package com.x.y installed for user: 10"))
        assertEquals(
            "Error: package not found",
            SecondSpaceShizuku.cloneError("Error: package not found")
        )
        assertTrue(SecondSpaceShizuku.cloneError("")!!.contains("no answer"))
    }

    @Test
    fun successVerdictReadsPmOutput() {
        assertNull(SecondSpaceShizuku.successError("Success"))
        assertNull(SecondSpaceShizuku.successError("Success: removed user 10"))
        assertEquals(
            "Failure [DELETE_FAILED_INTERNAL_ERROR]",
            SecondSpaceShizuku.successError("Failure [DELETE_FAILED_INTERNAL_ERROR]")
        )
    }
}

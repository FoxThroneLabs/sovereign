package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test

class PassphrasePolicyTest {

    @get:Rule val texts = EnglishTexts()

    @Test
    fun emptyAndBlankAreRejected() {
        assertEquals("Password cannot be empty.", PassphrasePolicy.problem(""))
        assertEquals("Password cannot be empty.", PassphrasePolicy.problem("              "))
    }

    @Test
    fun shortIsRejected() {
        assertNotNull(PassphrasePolicy.problem("a"))
        assertNotNull(PassphrasePolicy.problem("Tr0ub4dor&3")) // 11 characters
    }

    @Test
    fun longButRepetitiveIsRejected() {
        assertNotNull(PassphrasePolicy.problem("aaaaaaaaaaaaaaaaaaaa"))
        assertNotNull(PassphrasePolicy.problem("abababababababab"))
        assertNotNull(PassphrasePolicy.problem("abcdabcdabcdabcd")) // 4 distinct
    }

    @Test
    fun reasonablePassphrasesPass() {
        assertNull(PassphrasePolicy.problem("Tr0ub4dor&3x")) // exactly 12
        assertNull(PassphrasePolicy.problem("correct horse battery staple"))
    }

    @Test
    fun lengthCountsCharactersNotUtf16Units() {
        // 11 emoji are 22 UTF-16 units but only 11 characters: still too short.
        val elevenEmoji = "😀😁😂🤣😃😄😅😆😉😊😋"
        assertEquals("Use at least 12 characters.", PassphrasePolicy.problem(elevenEmoji))
        assertNull(PassphrasePolicy.problem(elevenEmoji + "😎"))
    }

    @Test
    fun requireThrowsWithTheSameMessage() {
        val e = assertThrows(IllegalArgumentException::class.java) { PassphrasePolicy.require("short") }
        assertEquals("Use at least 12 characters.", e.message)
        PassphrasePolicy.require("correct horse battery staple")
    }
}

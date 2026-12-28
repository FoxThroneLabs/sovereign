package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CardRulesTest {

    @get:Rule val texts = EnglishTexts()

    // Well-known issuer test numbers, all Luhn-valid.
    @Test
    fun luhnAcceptsRealTestNumbers() {
        assertTrue(CardRules.luhnValid("4242424242424242")) // Visa
        assertTrue(CardRules.luhnValid("5555555555554444")) // Mastercard
        assertTrue(CardRules.luhnValid("2223577120017656")) // Mastercard 2-series
        assertTrue(CardRules.luhnValid("378282246310005"))  // Amex
        assertTrue(CardRules.luhnValid("6011111111111117")) // Discover
        assertTrue(CardRules.luhnValid("4242 4242 4242 4242")) // spaces tolerated
    }

    @Test
    fun luhnRejectsMistypedNumbers() {
        assertFalse(CardRules.luhnValid("4242424242424241")) // one digit off
        assertFalse(CardRules.luhnValid("5555555555554445"))
        assertFalse(CardRules.luhnValid("1234567890123"))
        assertFalse(CardRules.luhnValid(""))
        assertFalse(CardRules.luhnValid("4242"))            // too short
        assertFalse(CardRules.luhnValid("42424242424242424242")) // too long
        assertFalse(CardRules.luhnValid("424242424242424x")) // letters are not digits
    }

    @Test
    fun brandDetectionFromPrefix() {
        assertEquals(CardBrand.VISA, CardRules.brandOf("4242424242424242"))
        assertEquals(CardBrand.MASTERCARD, CardRules.brandOf("5555555555554444"))
        assertEquals(CardBrand.MASTERCARD, CardRules.brandOf("5100000000000000"))
        assertEquals(CardBrand.MASTERCARD, CardRules.brandOf("2223577120017656"))
        assertEquals(CardBrand.MASTERCARD, CardRules.brandOf("2720990000000000"))
        assertEquals(CardBrand.AMEX, CardRules.brandOf("378282246310005"))
        assertEquals(CardBrand.AMEX, CardRules.brandOf("340000000000009"))
        assertEquals(CardBrand.DISCOVER, CardRules.brandOf("6011111111111117"))
        assertEquals(CardBrand.DISCOVER, CardRules.brandOf("6500000000000002"))
        assertEquals(CardBrand.DISCOVER, CardRules.brandOf("6440000000000000"))
        assertEquals(CardBrand.OTHER, CardRules.brandOf("3530111333300000")) // JCB
        assertEquals(CardBrand.OTHER, CardRules.brandOf(""))
    }

    @Test
    fun maskingShowsOnlyTheLastFour() {
        assertEquals("•••• 4242", CardRules.masked("4242424242424242"))
        assertEquals("•••• 0005", CardRules.masked("378282246310005"))
        assertEquals("•••• 4242", CardRules.masked("4242 4242 4242 4242"))
        assertEquals("123", CardRules.masked("123"))
        assertEquals("", CardRules.masked(""))
    }

    @Test
    fun groupedSpacesTheFullNumberInFours() {
        assertEquals("4242 4242 4242 4242", CardRules.grouped("4242424242424242"))
        assertEquals("3782 8224 6310 005", CardRules.grouped("378282246310005"))
    }

    @Test
    fun expiryValidation() {
        // December 2026 as "now".
        assertNull(CardRules.expiryProblem("12/26", 2026, 12)) // current month still valid
        assertNull(CardRules.expiryProblem("01/27", 2026, 12))
        assertNull(CardRules.expiryProblem("08/28", 2026, 12))
        assertTrue(CardRules.expiryProblem("11/26", 2026, 12)!!.contains("expired"))
        assertTrue(CardRules.expiryProblem("01/20", 2026, 12)!!.contains("expired"))
        assertTrue(CardRules.expiryProblem("13/28", 2026, 12)!!.contains("01 to 12"))
        assertTrue(CardRules.expiryProblem("00/28", 2026, 12)!!.contains("01 to 12"))
        assertTrue(CardRules.expiryProblem("1228", 2026, 12)!!.contains("MM/YY"))
        assertTrue(CardRules.expiryProblem("8/28", 2026, 12)!!.contains("MM/YY"))
        assertTrue(CardRules.expiryProblem("", 2026, 12)!!.contains("MM/YY"))
    }

    @Test
    fun expiryInputFormatsAsYouType() {
        assertEquals("", CardRules.formatExpiryInput(""))
        assertEquals("1", CardRules.formatExpiryInput("1"))
        assertEquals("12", CardRules.formatExpiryInput("12"))
        assertEquals("12/2", CardRules.formatExpiryInput("122"))
        assertEquals("12/28", CardRules.formatExpiryInput("1228"))
        assertEquals("12/28", CardRules.formatExpiryInput("12/28"))
        assertEquals("12/28", CardRules.formatExpiryInput("12285")) // fifth digit dropped
    }

    @Test
    fun numberProblemExplainsItself() {
        assertNull(CardRules.numberProblem("4242424242424242"))
        assertTrue(CardRules.numberProblem("")!!.contains("required"))
        assertTrue(CardRules.numberProblem("4242")!!.contains("12 to 19"))
        assertTrue(CardRules.numberProblem("4242424242424241")!!.contains("check out"))
        assertTrue(CardRules.numberProblem("4242abcd4242")!!.contains("only contain digits"))
    }
}

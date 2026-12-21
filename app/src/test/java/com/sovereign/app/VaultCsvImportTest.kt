package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the common password-manager CSV exports plus RFC-4180 quoting edges. */
class VaultCsvImportTest {

    @Test fun chromeFormat() {
        val csv = "name,url,username,password,note\n" +
            "GitHub,https://github.com,alice,s3cret,my note\n" +
            "Gmail,https://mail.google.com,alice@gmail.com,hunter2,\n"
        val r = VaultCsvImport.parse(csv)
        assertNull(r.error)
        assertEquals(2, r.entries.size)
        assertEquals("GitHub", r.entries[0].name)
        assertEquals("https://github.com", r.entries[0].url)
        assertEquals("alice", r.entries[0].username)
        assertEquals("s3cret", r.entries[0].password)
        assertEquals("my note", r.entries[0].notes)
    }

    @Test fun bitwardenFormat() {
        val csv = "folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp\n" +
            ",,login,Reddit,,,0,https://reddit.com,bob,p@ss,\n"
        val r = VaultCsvImport.parse(csv)
        assertNull(r.error)
        assertEquals(1, r.entries.size)
        assertEquals("Reddit", r.entries[0].name)
        assertEquals("https://reddit.com", r.entries[0].url)
        assertEquals("bob", r.entries[0].username)
        assertEquals("p@ss", r.entries[0].password)
        assertEquals("Bitwarden", r.detected)
    }

    @Test fun lastpassFormat() {
        val csv = "url,username,password,extra,name,grouping,fav\n" +
            "https://example.com,carol,pw123,some notes,Example,Work,0\n"
        val r = VaultCsvImport.parse(csv)
        assertNull(r.error)
        assertEquals(1, r.entries.size)
        assertEquals("Example", r.entries[0].name)
        assertEquals("carol", r.entries[0].username)
        assertEquals("pw123", r.entries[0].password)
        assertEquals("some notes", r.entries[0].notes)
        assertEquals("LastPass", r.detected)
    }

    @Test fun keepassQuotedHeader() {
        val csv = "\"Group\",\"Title\",\"Username\",\"Password\",\"URL\",\"Notes\"\n" +
            "\"Root\",\"Bank\",\"dave\",\"money\",\"https://bank.com\",\"careful\"\n"
        val r = VaultCsvImport.parse(csv)
        assertNull(r.error)
        assertEquals(1, r.entries.size)
        assertEquals("Bank", r.entries[0].name)
        assertEquals("dave", r.entries[0].username)
        assertEquals("money", r.entries[0].password)
        assertEquals("https://bank.com", r.entries[0].url)
        assertEquals("careful", r.entries[0].notes)
    }

    @Test fun quotedCommasAndNewlines() {
        val csv = "name,url,username,password,note\n" +
            "\"Acme, Inc\",https://acme.com,eve,\"pa,ss\",\"line1\nline2\"\n"
        val r = VaultCsvImport.parse(csv)
        assertNull(r.error)
        assertEquals(1, r.entries.size)
        assertEquals("Acme, Inc", r.entries[0].name)
        assertEquals("pa,ss", r.entries[0].password)
        assertEquals("line1\nline2", r.entries[0].notes)
    }

    @Test fun escapedQuotes() {
        val csv = "name,username,password\n" +
            "\"She said \"\"hi\"\"\",frank,pw\n"
        val r = VaultCsvImport.parse(csv)
        assertEquals(1, r.entries.size)
        assertEquals("She said \"hi\"", r.entries[0].name)
    }

    @Test fun passwordKeepsSpaces() {
        val csv = "name,username,password\nSite,u,\" pw \"\n"
        val r = VaultCsvImport.parse(csv)
        assertEquals(1, r.entries.size)
        assertEquals(" pw ", r.entries[0].password)
    }

    @Test fun skipsRowsWithoutCredentials() {
        val csv = "name,url,username,password,note\n" +
            "Empty,https://x.com,,,just a note\n" +
            "Good,https://y.com,user,pw,\n"
        val r = VaultCsvImport.parse(csv)
        assertEquals(1, r.entries.size)
        assertEquals(1, r.skippedBlank)
        assertEquals(2, r.rowsSeen)
    }

    @Test fun nameFallsBackToHostThenUsername() {
        val csv = "url,username,password\n" +
            "https://www.netflix.com/browse,greg,pw\n" +
            ",helen,pw2\n"
        val r = VaultCsvImport.parse(csv)
        assertEquals(2, r.entries.size)
        assertEquals("netflix.com", r.entries[0].name)
        assertEquals("helen", r.entries[1].name)
    }

    @Test fun bomStripped() {
        val csv = "\uFEFFname,username,password\nSite,u,p\n"
        val r = VaultCsvImport.parse(csv)
        assertNull(r.error)
        assertEquals(1, r.entries.size)
        assertEquals("Site", r.entries[0].name)
    }

    @Test fun noTrailingNewline() {
        val csv = "name,username,password\nSite,u,p"
        val r = VaultCsvImport.parse(csv)
        assertEquals(1, r.entries.size)
        assertEquals("p", r.entries[0].password)
    }

    @Test fun errorOnUnrecognizedColumns() {
        val r = VaultCsvImport.parse("foo,bar,baz\n1,2,3\n")
        assertTrue(r.error != null)
        assertTrue(r.entries.isEmpty())
    }

    @Test fun errorOnEmpty() {
        assertTrue(VaultCsvImport.parse("").error != null)
        assertTrue(VaultCsvImport.parse("   ").error != null)
    }
}

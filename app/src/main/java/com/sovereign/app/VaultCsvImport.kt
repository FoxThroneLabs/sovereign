package com.sovereign.app

/**
 * Imports login entries from a CSV exported by another password manager.
 *
 * Nothing here touches the vault or the UI — it only turns CSV text into
 * [VaultEntry] rows plus a summary, so it is easy to test and reason about.
 * The caller (the Vault UI) reads the picked file, calls [parse], then hands
 * the entries to the vault's batch add.
 *
 * Column mapping is by header name (case-insensitive), so exports from the
 * common managers work without the user mapping anything:
 *   - Chrome / Edge / Brave : name,url,username,password,note
 *   - Bitwarden             : name,login_uri,login_username,login_password,notes,…
 *   - LastPass              : url,username,password,extra,name,grouping
 *   - KeePass               : Title,Username,Password,URL,Notes
 *   - 1Password             : Title,Url,Username,Password,Notes,…
 */
object VaultCsvImport {

    /** Outcome of a parse: the logins found, plus counts for the result dialog. */
    data class Result(
        val entries: List<VaultEntry>,
        val rowsSeen: Int = 0,        // data rows (header excluded)
        val skippedBlank: Int = 0,    // rows with no username AND no password
        val detected: String = "",    // friendly source label, e.g. "Bitwarden"
        val error: String? = null,    // non-null => nothing was imported
    )

    private fun err(message: String) = Result(emptyList(), error = message)

    // Header aliases → logical field. First match in a row's headers wins.
    private val NAME_KEYS = listOf("name", "title", "account", "item")
    private val URL_KEYS = listOf("url", "uri", "login_uri", "website", "web site", "hostname", "host")
    private val USER_KEYS = listOf("username", "login_username", "user", "user name", "login", "email", "e-mail")
    private val PASS_KEYS = listOf("password", "login_password", "pass", "passwd")
    private val NOTE_KEYS = listOf("notes", "note", "extra", "comments", "memo")

    /**
     * Parse CSV [text] into login entries. Returns [Result.error] (and no
     * entries) when the text is empty or no password/username column can be
     * found — the two signals that this isn't a recognizable login export.
     */
    fun parse(text: String): Result {
        val clean = text.removePrefix("\uFEFF") // strip UTF-8 BOM
        if (clean.isBlank()) return err("The file is empty.")

        val rows = tokenize(clean)
        if (rows.isEmpty()) return err("The file is empty.")

        val header = rows.first().map { it.trim().lowercase() }
        fun indexOf(keys: List<String>): Int =
            header.indexOfFirst { it in keys }.let { if (it >= 0) it else -1 }

        val nameIdx = indexOf(NAME_KEYS)
        val urlIdx = indexOf(URL_KEYS)
        val userIdx = indexOf(USER_KEYS)
        val passIdx = indexOf(PASS_KEYS)
        val noteIdx = indexOf(NOTE_KEYS)

        if (passIdx < 0 && userIdx < 0) {
            return err(
                "Couldn't recognize the columns. Export your other manager's " +
                    "passwords as CSV — it should have username and password columns."
            )
        }

        val detected = detectSource(header)
        val entries = ArrayList<VaultEntry>()
        var skippedBlank = 0
        var rowsSeen = 0

        for (r in 1 until rows.size) {
            val row = rows[r]
            if (row.isEmpty() || row.all { it.isBlank() }) continue
            rowsSeen++
            fun cell(idx: Int): String = if (idx in row.indices) row[idx].trim() else ""

            val username = cell(userIdx)
            // Keep the password exactly as stored — never trim it; a real
            // password can legitimately begin or end with a space.
            val password = if (passIdx in row.indices) row[passIdx] else ""
            val url = cell(urlIdx)
            val notes = cell(noteIdx)
            // A login with neither a username nor a password carries nothing worth storing.
            if (username.isBlank() && password.isBlank()) {
                skippedBlank++
                continue
            }
            val name = cell(nameIdx).ifBlank { hostOf(url) }.ifBlank { username }.ifBlank { "Imported login" }

            entries.add(
                VaultEntry(
                    name = name,
                    url = url,
                    username = username,
                    password = password,
                    notes = notes,
                )
            )
        }

        if (entries.isEmpty()) {
            return Result(
                entries = emptyList(),
                rowsSeen = rowsSeen,
                skippedBlank = skippedBlank,
                detected = detected,
                error = "No logins found in the file.",
            )
        }
        return Result(entries, rowsSeen, skippedBlank, detected)
    }

    /** Best-effort friendly label for the result dialog; cosmetic only. */
    private fun detectSource(header: List<String>): String = when {
        header.any { it.startsWith("login_") } -> "Bitwarden"
        header.contains("grouping") && header.contains("extra") -> "LastPass"
        header.contains("otpauth") || header.contains("type") && header.contains("title") -> "1Password"
        header.contains("note") && header.contains("name") && header.contains("url") -> "Chrome / Edge"
        else -> "CSV"
    }

    /** Bare host from a URL, for naming rows that lack a name column. */
    private fun hostOf(url: String): String {
        if (url.isBlank()) return ""
        return runCatching {
            val withScheme = if (url.contains("://")) url else "https://$url"
            java.net.URI(withScheme).host?.removePrefix("www.") ?: ""
        }.getOrDefault("")
    }

    /**
     * RFC-4180 tokenizer: splits CSV into rows of fields, honoring quoted
     * fields (which may contain commas and newlines) and the "" escape for a
     * literal quote. Accepts LF or CRLF line endings.
     */
    private fun tokenize(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var field = StringBuilder()
        var row = ArrayList<String>()
        var inQuotes = false
        var i = 0
        val n = text.length

        fun endField() { row.add(field.toString()); field = StringBuilder() }
        fun endRow() { endField(); rows.add(row); row = ArrayList() }

        while (i < n) {
            val c = text[i]
            if (inQuotes) {
                when {
                    c == '"' && i + 1 < n && text[i + 1] == '"' -> { field.append('"'); i++ }
                    c == '"' -> inQuotes = false
                    else -> field.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> endField()
                    '\r' -> { if (i + 1 < n && text[i + 1] == '\n') i++; endRow() }
                    '\n' -> endRow()
                    else -> field.append(c)
                }
            }
            i++
        }
        // Flush the trailing field/row when the file doesn't end in a newline.
        if (field.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }
}

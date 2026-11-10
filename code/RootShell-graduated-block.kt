object RootShell {

    /**
     * Root command execution, graduated (Phase 3 step 4): commands no
     * longer spawn a `su` process from the app — under SELinux an app
     * can neither find nor execute one. They run through SovereignSu,
     * which asks sovereignd over its token-locked socket to run them
     * as root. Public API and error-string contract unchanged:
     * failures still come back as "Error: <word>".
     */

    suspend fun execute(command: String): String = withContext(Dispatchers.IO) {
        val r = SovereignSu.execShell(command)
        if (r.daemonError != null) {
            "Error: ${r.daemonError}"
        } else {
            r.stdoutText.trim()
        }
    }

    suspend fun executeWithErr(command: String): String = withContext(Dispatchers.IO) {
        val r = SovereignSu.execShell(command)
        if (r.daemonError != null) {
            "Error: ${r.daemonError}"
        } else {
            listOf(r.stdoutText.trim(), r.stderrText.trim())
                .filter { it.isNotEmpty() }
                .joinToString(separator = "\n")
        }
    }

    suspend fun isRooted(): Boolean = withContext(Dispatchers.IO) {
        SovereignSu.isRoot()
    }
}

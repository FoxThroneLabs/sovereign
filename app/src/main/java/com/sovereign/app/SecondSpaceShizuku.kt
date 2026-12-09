package com.sovereign.app

import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/**
 * Second Space's Shizuku lane: Clone, Remove and Delete for the
 * managed-profile space, driven from the MAIN profile through a
 * Shizuku shell (uid 2000) instead of the cross-profile bridge.
 *
 * Why this lane exists: on current Android builds the system never
 * offers the INTERACT_ACROSS_PROFILES consent the bridge waits on
 * (the Second Space card has said so on device since Dec 8, 2026),
 * so every order that rides SecondSpace.sendToSpace - clone and
 * delete above all - is dead on those builds. A Shizuku shell needs
 * no cross-profile anything: pm takes a user id and acts directly.
 * Freeze/unfreeze keep their working command-door route; this lane
 * covers only what the bridge could not deliver.
 *
 * The Root Second Space (RootSecondSpace.kt) is a DIFFERENT space -
 * a secondary user driven by root. This lane never touches it:
 * profile resolution excludes that user by name and prefers the
 * managed-profile flag.
 *
 * Every operation verifies its own result (the package list is
 * re-read after a clone or remove; the user list after a delete),
 * so a success reported here was seen, not assumed.
 */
object SecondSpaceShizuku {

    private const val REQUEST_CODE = 2609

    /** FLAG_MANAGED_PROFILE in UserInfo flags. */
    private const val FLAG_MANAGED_PROFILE = 0x10

    /** Package names safe to hand to a shell: word chars and dots only. */
    private val SAFE_PACKAGE = Regex("^[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)*$")

    // ---------------------------------------------------------------
    // Access state
    // ---------------------------------------------------------------

    /** True when a Shizuku server (ours or the Shizuku app's) answers. */
    fun binderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Exception) {
        false
    }

    /** True when the server answers AND Sovereign holds the grant. */
    fun hasAccess(): Boolean {
        if (!binderAlive()) return false
        return try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: Exception) {
            false
        }
    }

    /** Ask for the grant; the answer lands in the server's grant store. */
    fun requestAccess() {
        try {
            Shizuku.requestPermission(REQUEST_CODE)
        } catch (e: Exception) {
            // No binder, no prompt - the card's Refresh re-reads state.
        }
    }

    // ---------------------------------------------------------------
    // Shell
    // ---------------------------------------------------------------

    data class ShellResult(val output: String, val exitCode: Int)

    /**
     * Run one command on the Shizuku server and return everything it
     * printed (stdout and stderr together) with its exit code. Uses
     * the same reflective newProcess call Stage3Shizuku's self-test
     * proved against this vendored client: Shizuku.newProcess is
     * private upstream, and the signature is pinned by our own copy.
     */
    suspend fun shell(command: String): ShellResult = withContext(Dispatchers.IO) {
        try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val process = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            val out = try {
                process.inputStream.bufferedReader().readText()
            } catch (e: Exception) {
                ""
            }
            val err = try {
                process.errorStream.bufferedReader().readText()
            } catch (e: Exception) {
                ""
            }
            val code = try {
                process.waitFor()
            } catch (e: Exception) {
                -1
            }
            ShellResult((out + err).trim(), code)
        } catch (e: Exception) {
            ShellResult("Shizuku shell failed: ${e.javaClass.simpleName}: ${e.message}", -1)
        }
    }

    // ---------------------------------------------------------------
    // Pure parsing / verdict rules (unit-tested)
    // ---------------------------------------------------------------

    data class SpaceUserLite(val id: Int, val name: String, val flags: Int)

    /** Parse `pm list users` output (same line shape RootSecondSpace reads). */
    fun parseUsers(output: String): List<SpaceUserLite> {
        val re = Regex("""UserInfo\{(\d+):(.*?):([0-9a-fA-F]+)\}""")
        return re.findAll(output).mapNotNull { m ->
            val id = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val flags = m.groupValues[3].toIntOrNull(16) ?: return@mapNotNull null
            SpaceUserLite(id = id, name = m.groupValues[2], flags = flags)
        }.toList()
    }

    /**
     * Which listed user is THIS space (the managed profile)? Rules:
     * never the owner (id 0), never the Root Second Space's user
     * (excluded by its recorded name), prefer a user carrying the
     * managed-profile flag; with no flag match, a single remaining
     * candidate is the answer and several mean we cannot tell - say
     * so (null) rather than guess at someone else's user.
     */
    fun resolveProfileUserId(users: List<SpaceUserLite>): Int? {
        val candidates = users.filter { it.id != 0 && it.name != RootSecondSpace.SPACE_NAME }
        if (candidates.isEmpty()) return null
        val managed = candidates.filter { (it.flags and FLAG_MANAGED_PROFILE) != 0 }
        if (managed.isNotEmpty()) return managed.first().id
        return if (candidates.size == 1) candidates.first().id else null
    }

    /** Parse `pm list packages --user N` output ("package:com.x" lines). */
    fun parsePackageList(output: String): Set<String> =
        output.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    /** Null when a clone's output says the package landed; else why not. */
    fun cloneError(output: String): String? =
        if (output.contains("installed for user")) null
        else output.lineSequence().firstOrNull { it.isNotBlank() }?.take(160) ?: "pm gave no answer"

    /** Null when an uninstall/remove-user output says Success; else why not. */
    fun successError(output: String): String? =
        if (output.contains("Success")) null
        else output.lineSequence().firstOrNull { it.isNotBlank() }?.take(160) ?: "pm gave no answer"

    // ---------------------------------------------------------------
    // Operations (null = done and verified; otherwise the reason)
    // ---------------------------------------------------------------

    /** The managed profile's user id, resolved live from the shell. */
    suspend fun profileUserId(): Int? {
        val out = shell("pm list users")
        return resolveProfileUserId(parseUsers(out.output))
    }

    /** Packages the shell says live inside the space right now. */
    suspend fun spacePackages(): Set<String> {
        val id = profileUserId() ?: return emptySet()
        val out = shell("pm list packages --user $id")
        return parsePackageList(out.output)
    }

    /** Clone a main-space app into the space (install-existing for its user). */
    suspend fun cloneApp(pkg: String): String? {
        if (!SAFE_PACKAGE.matches(pkg)) return "unsafe package name: $pkg"
        val id = profileUserId() ?: return "Second Space not found from the shell side"
        val out = shell("pm install-existing --user $id $pkg")
        cloneError(out.output)?.let { return it }
        return if (spacePackages().contains(pkg)) null
        else "pm said it cloned, but the space does not list $pkg"
    }

    /** Remove one app from the space only (the main-space copy stays). */
    suspend fun removeApp(pkg: String): String? {
        if (!SAFE_PACKAGE.matches(pkg)) return "unsafe package name: $pkg"
        val id = profileUserId() ?: return "Second Space not found from the shell side"
        val out = shell("pm uninstall --user $id $pkg")
        successError(out.output)?.let { return it }
        return if (!spacePackages().contains(pkg)) null
        else "pm said it removed, but the space still lists $pkg"
    }

    /** Delete the whole space (remove its user) and verify it is gone. */
    suspend fun deleteSpace(): String? {
        val id = profileUserId() ?: return "Second Space not found from the shell side"
        val out = shell("pm remove-user $id")
        successError(out.output)?.let { return it }
        val stillThere = parseUsers(shell("pm list users").output).any { it.id == id }
        return if (!stillThere) null
        else "Android says it removed the space, but user $id is still listed"
    }
}

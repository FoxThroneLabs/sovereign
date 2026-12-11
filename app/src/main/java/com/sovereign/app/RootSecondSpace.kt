package com.sovereign.app

import android.content.Context
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Root Second Space: a real, MIUI-style second space - a separate Android
 * SECONDARY USER with its own fully isolated apps, accounts and data - that
 * Sovereign creates and drives through its OWN ROOT, on device.
 *
 * Why root and not the alternatives:
 *  - The managed-profile Second Space (SecondSpace.kt) leans on Android's
 *    stock profile machinery and its cross-profile bridge, which current
 *    builds keep locking down.
 *  - A Shizuku/wireless-ADB lane dies the moment the phone leaves the Wi-Fi
 *    it was paired on. Root lives on the device, so this works anywhere.
 *
 * Every privileged step runs through RootShell.execute (the daemon's
 * root lane), and the RAW result is surfaced, so a failure is read from
 * evidence, not guessed at. Nothing here can reach user 0 except to
 * switch back to it: removal is hard-guarded against user 0 and against
 * any user that is not the one WE named "Sovereign Space".
 */
object RootSecondSpace {
    private const val TAG = "SovereignRootSpace"
    // Single token on purpose: a name with a space gets truncated by the
    // shell quoting on the way through the root lane (proven in CF - a
    // "Sovereign Space" create came back named just "Sovereign"), which
    // would break the exact-name match that find/remove rely on.
    const val SPACE_NAME = "SovereignSpace"
    private const val OWNER_ID = 0

    data class SpaceUser(val id: Int, val name: String, val flags: String, val running: Boolean)

    /** Parse `pm list users` into the users it lists. */
    fun parseUsers(output: String): List<SpaceUser> {
        // Lines look like:  UserInfo{10:Sovereign Space:410} running
        val re = Regex("""UserInfo\{(\d+):(.*?):([0-9a-fA-F]+)\}([^\n]*)""")
        return re.findAll(output).mapNotNull { m ->
            val id = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val tail = m.groupValues[4]
            SpaceUser(
                id = id,
                name = m.groupValues[2],
                flags = m.groupValues[3],
                running = tail.contains("running")
            )
        }.toList()
    }

    suspend fun listUsers(): List<SpaceUser> {
        val out = RootShell.execute("pm list users")
        if (out.startsWith("Error:")) {
            Log.w(TAG, "pm list users failed: $out")
            return emptyList()
        }
        return parseUsers(out)
    }

    /** The secondary user WE created for the space, or null if none. */
    suspend fun spaceUser(): SpaceUser? =
        listUsers().firstOrNull { it.id != OWNER_ID && it.name == SPACE_NAME }

    /** The id of the user currently in the foreground (owner on failure). */
    suspend fun currentUserId(): Int {
        val out = RootShell.execute("am get-current-user")
        val id = out.trim().toIntOrNull()
        if (id != null) return id
        // Older builds without am get-current-user: fall back to dumpsys.
        val d = RootShell.execute("dumpsys activity | grep -m1 mCurrentUserId")
        return Regex("""mCurrentUserId=(\d+)""").find(d)?.groupValues?.get(1)?.toIntOrNull() ?: OWNER_ID
    }

    /**
     * Create the space if it does not exist, start it, and install
     * Sovereign into it so there is always a way to drive it from inside.
     * Returns a human report of what happened (and the space's id on
     * success).
     */
    suspend fun createSpace(context: Context): String {
        val existing = spaceUser()
        if (existing != null) return "Space already exists (user ${existing.id})."
        val out = RootShell.execute("pm create-user $SPACE_NAME")
        // Success line: "Success: created user id 10"
        val id = Regex("""id (\d+)""").find(out)?.groupValues?.get(1)?.toIntOrNull()
            ?: return "Create failed: $out"
        if (id == OWNER_ID) return "Refusing to proceed: create returned user 0."
        val steps = mutableListOf("created user $id")
        // Start the user so it can host apps.
        val start = RootShell.execute("am start-user $id")
        steps += if (start.startsWith("Error:")) "start: $start" else "started"
        // Put Sovereign itself in the space.
        val install = RootShell.execute("pm install-existing --user $id ${context.packageName}")
        steps += if (install.startsWith("Error:")) "install self: $install" else "Sovereign installed in space"
        return "Second Space ready - " + steps.joinToString("; ")
    }

    /** Bring the space to the foreground - the real "enter". */
    suspend fun enterSpace(): String {
        val sp = spaceUser() ?: return "No space to enter - create it first."
        // Make sure it's running, then switch the device to it.
        RootShell.execute("am start-user ${sp.id}")
        val out = RootShell.execute("am switch-user ${sp.id}")
        return if (out.startsWith("Error:")) "Enter failed: $out"
        else "Switched into the space (user ${sp.id})."
    }

    /** Switch back to the owner (main) user. */
    suspend fun leaveToOwner(): String {
        val out = RootShell.execute("am switch-user $OWNER_ID")
        return if (out.startsWith("Error:")) "Switch back failed: $out" else "Back on your main space."
    }

    /**
     * Install an already-present app into the space as an isolated
     * instance - no re-download, its own data.
     */
    suspend fun cloneApp(pkg: String): String {
        val sp = spaceUser() ?: return "No space yet."
        val out = RootShell.execute("pm install-existing --user ${sp.id} $pkg")
        return if (out.startsWith("Error:")) "Clone of $pkg failed: $out" else "Added $pkg to the space."
    }

    /**
     * Remove the space and everything in it. Hard-guarded: only the user
     * WE named, never user 0, is ever a target - a safety net against a
     * parse slip taking out the main user.
     */
    suspend fun removeSpace(): String {
        val sp = spaceUser() ?: return "No space to remove."
        if (sp.id == OWNER_ID || sp.name != SPACE_NAME) {
            return "Refusing to remove user ${sp.id} (${sp.name}) - not the Sovereign space."
        }
        // Return to the owner first so we never delete the foreground user.
        if (currentUserId() == sp.id) RootShell.execute("am switch-user $OWNER_ID")
        val out = RootShell.execute("pm remove-user ${sp.id}")
        return if (out.startsWith("Error:")) "Remove failed: $out" else "Space removed (user ${sp.id} deleted)."
    }

    /** Space storage usage, e.g. "214M". */
    suspend fun spaceStorage(): String {
        val sp = spaceUser() ?: return ""
        val du = RootShell.execute("du -sh /data/user/${sp.id} 2>/dev/null | cut -f1")
        return if (du.isBlank() || du.startsWith("Error:")) "" else du.trim()
    }
}

@Composable
fun RootSecondSpaceCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var rooted by remember { mutableStateOf<Boolean?>(null) }
    var space by remember { mutableStateOf<RootSecondSpace.SpaceUser?>(null) }
    var currentUser by remember { mutableStateOf(0) }
    var storage by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var showClone by remember { mutableStateOf(false) }
    var cloneApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    fun refresh() {
        scope.launch {
            rooted = withContext(Dispatchers.IO) { RootShell.isRooted() }
            space = RootSecondSpace.spaceUser()
            currentUser = RootSecondSpace.currentUserId()
            storage = RootSecondSpace.spaceStorage()
        }
    }

    LaunchedEffect(Unit) { refresh() }

    InfoCard("Second Space (root)") {
        Text(
            "A real second space: a separate Android user with its own apps, accounts and files, fully isolated from your main space. Sovereign creates and runs it through its own root, right on the device - so it works with no Wi-Fi, no Shizuku, and no stock Second Space.",
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(Modifier.height(8.dp))

        when (rooted) {
            null -> StatusRow("Root", "Checking...", false)
            false -> {
                StatusRow("Root", "Not available", false)
                Spacer(Modifier.height(6.dp))
                Text(
                    "This space needs live root. Sovereign's root isn't answering right now, so creating or entering a space would fail. Nothing was attempted.",
                    color = Color(0xFFF59E0B), fontSize = 12.sp
                )
            }
            true -> {
                StatusRow("Root", "Live", true)
                val sp = space
                StatusRow("Space", if (sp != null) "Created (user ${sp.id})" else "Not created yet", sp != null)
                if (sp != null) {
                    StatusRow("Now in", if (currentUser == sp.id) "the space" else "main space (user $currentUser)", currentUser == sp.id)
                    if (storage.isNotBlank()) StatusRow("Space storage", storage, true)
                }
                Spacer(Modifier.height(10.dp))

                if (sp == null) {
                    Button(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                note = withContext(Dispatchers.IO) { RootSecondSpace.createSpace(ctx) }
                                busy = false
                                refresh()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White)
                    ) { Text(if (busy) "Creating..." else "Create Second Space", fontWeight = FontWeight.Bold) }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !busy,
                            onClick = {
                                scope.launch {
                                    busy = true
                                    note = withContext(Dispatchers.IO) {
                                        if (currentUser == sp.id) RootSecondSpace.leaveToOwner()
                                        else RootSecondSpace.enterSpace()
                                    }
                                    busy = false
                                    refresh()
                                }
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White)
                        ) { Text(if (currentUser == sp.id) "Back to main" else "Enter space", fontWeight = FontWeight.Bold) }
                        Button(
                            enabled = !busy,
                            onClick = {
                                if (!showClone) {
                                    scope.launch {
                                        val pm = ctx.packageManager
                                        cloneApps = withContext(Dispatchers.IO) {
                                            pm.getInstalledApplications(0)
                                                .filter { (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 }
                                                .filter { it.packageName != ctx.packageName }
                                                .map { it.packageName to pm.getApplicationLabel(it).toString() }
                                                .sortedBy { it.second.lowercase() }
                                        }
                                        showClone = true
                                    }
                                } else showClone = false
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
                        ) { Text(if (showClone) "Hide apps" else "Add apps", fontSize = 13.sp) }
                    }

                    if (showClone) {
                        Spacer(Modifier.height(6.dp))
                        Text("Pick apps to add to the space (isolated copy, its own data):", color = Color(0xFF9CA3AF), fontSize = 11.sp)
                        cloneApps.take(60).forEach { (pkg, label) ->
                            Spacer(Modifier.height(4.dp))
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Button(
                                    enabled = !busy,
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            note = withContext(Dispatchers.IO) { RootSecondSpace.cloneApp(pkg) }
                                            busy = false
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
                                ) { Text("Add", fontSize = 11.sp) }
                            }
                        }
                        if (cloneApps.size > 60) Text("Showing the first 60 apps.", color = Color(0xFF9CA3AF), fontSize = 11.sp)
                    }

                    Spacer(Modifier.height(10.dp))
                    if (confirmRemove) {
                        Text(
                            "Remove the Second Space? Every app, account and file inside it is deleted. Your main space is untouched.",
                            color = Color(0xFFEF4444), fontSize = 12.sp, fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !busy,
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        note = withContext(Dispatchers.IO) { RootSecondSpace.removeSpace() }
                                        busy = false; confirmRemove = false
                                        refresh()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White)
                            ) { Text("Remove it", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                            Button(
                                onClick = { confirmRemove = false },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
                            ) { Text("Keep it", fontSize = 13.sp) }
                        }
                    } else {
                        Button(
                            onClick = { confirmRemove = true },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color(0xFFEF4444))
                        ) { Text("Remove Second Space", fontSize = 13.sp) }
                    }
                }
            }
        }

        if (note != null) {
            Spacer(Modifier.height(8.dp))
            Text(note!!, color = if (note!!.contains("failed", true) || note!!.contains("Error", true)) Color(0xFFEF4444) else Color(0xFF9CA3AF), fontSize = 11.sp)
        }
        Spacer(Modifier.height(6.dp))
        Button(
            onClick = { refresh() },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
        ) { Text("Refresh", fontSize = 12.sp) }
    }
}

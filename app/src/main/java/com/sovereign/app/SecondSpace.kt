package com.sovereign.app

import android.app.Activity
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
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
 * Second Space: a second phone inside the phone, Shelter-style. Sovereign
 * provisions an Android managed profile and becomes its profile owner; the
 * space gets its own apps, accounts and files, and its own lock. The main
 * instance and the in-space instance are the same app in two profiles -
 * they talk through cross-profile intents the profile owner allows.
 *
 * v1 (founder-approved Dec 1, 2026): create the space, see its status,
 * open Sovereign inside it, clone main-space apps into it, delete it.
 * No root needed - this is stock Android profile machinery. Deleting the
 * space removes the profile and everything in it, nothing else.
 */
class SecondSpaceAdminReceiver : DeviceAdminReceiver() {
    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        super.onProfileProvisioningComplete(context, intent)
        // Runs INSIDE the new profile, as its profile owner.
        SecondSpace.ensureSpaceSetup(context)
    }
}

class SecondSpaceActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Runs INSIDE the space (reached by a cross-profile intent from the
        // main instance). Acts as profile owner, reports by toast, leaves.
        // Guard: if an intent ever lands in the MAIN profile instead, the
        // owner-only calls below would all throw - say so on the record.
        if (!SecondSpace.runningInSpace(this)) {
            SecondSpace.recordResult(this, "Action ${intent?.action} arrived in the MAIN profile, not the space - cross-profile delivery failed.")
            finish()
            return
        }
        try {
            when (intent?.action) {
                SecondSpace.ACTION_CLONE -> {
                    val pkg = intent.getStringExtra(SecondSpace.EXTRA_PKG)
                    if (pkg != null) {
                        val err = SecondSpace.installExistingDetailed(this, pkg)
                        SecondSpace.recordResult(this,
                            if (err == null) "Clone of $pkg worked." else "Clone of $pkg failed: $err")
                        Toast.makeText(
                            this,
                            if (err == null) "Cloned into Second Space" else "Clone failed: $err",
                            if (err == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
                        ).show()
                    }
                }
                SecondSpace.ACTION_WIPE -> {
                    val err = SecondSpace.wipeSpace(this)
                    SecondSpace.recordResult(this,
                        if (err == null) "Delete started." else "Delete failed: $err")
                    Toast.makeText(
                        this,
                        if (err == null) "Deleting Second Space..." else "Delete failed: $err",
                        if (err == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
                    ).show()
                }
                SecondSpace.ACTION_FREEZE -> {
                    val n = SecondSpace.setAllAppsHidden(this, true)
                    Toast.makeText(this, "Second Space off - $n apps hidden", Toast.LENGTH_SHORT).show()
                }
                SecondSpace.ACTION_UNFREEZE -> {
                    val n = SecondSpace.setAllAppsHidden(this, false)
                    Toast.makeText(this, "Second Space on - $n apps back", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: Exception) { }
        finish()
    }
}

object SecondSpace {
    const val ACTION_CLONE = "com.sovereign.app.SECONDSPACE_CLONE"
    const val ACTION_WIPE = "com.sovereign.app.SECONDSPACE_WIPE"
    const val ACTION_FREEZE = "com.sovereign.app.SECONDSPACE_FREEZE"
    const val ACTION_UNFREEZE = "com.sovereign.app.SECONDSPACE_UNFREEZE"
    const val EXTRA_PKG = "pkg"

    /**
     * The last space action's FULL result, kept in this profile's own
     * prefs so it can be read on screen - toasts cut long error text
     * off, and a truncated SecurityException cost a whole round once.
     */
    fun recordResult(context: Context, text: String) {
        try {
            context.getSharedPreferences("second_space_local", Context.MODE_PRIVATE)
                .edit().putString("last_action", text).apply()
        } catch (e: Exception) { }
    }

    fun lastResult(context: Context): String? = try {
        context.getSharedPreferences("second_space_local", Context.MODE_PRIVATE)
            .getString("last_action", null)
    } catch (e: Exception) { null }

    fun adminComponent(context: Context): ComponentName =
        ComponentName(context, SecondSpaceAdminReceiver::class.java)

    fun dpm(context: Context): DevicePolicyManager =
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    /** True when THIS instance of Sovereign runs inside the space. */
    fun runningInSpace(context: Context): Boolean = try {
        dpm(context).isProfileOwnerApp(context.packageName)
    } catch (e: Exception) { false }

    /** The space's user handle, seen from the main instance; null if none. */
    fun spaceHandle(context: Context): UserHandle? = try {
        val um = context.getSystemService(Context.USER_SERVICE) as UserManager
        val me = Process.myUserHandle()
        um.userProfiles.firstOrNull { it != me }
    } catch (e: Exception) { null }

    /** True when Sovereign itself is installed inside the space. */
    fun sovereignInSpace(context: Context): Boolean {
        val handle = spaceHandle(context) ?: return false
        return try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            launcherApps.getActivityList(context.packageName, handle).isNotEmpty()
        } catch (e: Exception) { false }
    }

    fun provisionIntent(context: Context): Intent =
        Intent(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE).apply {
            putExtra(DevicePolicyManager.EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME, adminComponent(context))
            putExtra(DevicePolicyManager.EXTRA_PROVISIONING_SKIP_ENCRYPTION, true)
        }

    /**
     * In-space setup, safe to re-run: (re)registers the cross-profile
     * intent filters for every main-to-space action, names the profile,
     * enables it, and makes Sovereign Space Home the space's home
     * screen. Runs at provisioning, and again whenever Sovereign opens
     * inside the space, so spaces created by older builds pick up the
     * newer actions without being recreated.
     */
    fun ensureSpaceSetup(context: Context) {
        try {
            val dpm = dpm(context)
            val admin = adminComponent(context)
            val filter = IntentFilter().apply {
                addAction(ACTION_CLONE)
                addAction(ACTION_WIPE)
                addAction(ACTION_FREEZE)
                addAction(ACTION_UNFREEZE)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addCrossProfileIntentFilter(admin, filter, DevicePolicyManager.FLAG_PARENT_CAN_ACCESS_MANAGED)
            try {
                // The bridge back: without a MANAGED_CAN_ACCESS_PARENT
                // filter for ACTION_MAIN, the in-space Exit button
                // (LauncherApps start into the parent profile) is
                // refused and the space can only be left through the
                // launcher's profile tab.
                val exitFilter = IntentFilter(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    addCategory(Intent.CATEGORY_DEFAULT)
                }
                dpm.addCrossProfileIntentFilter(admin, exitFilter, DevicePolicyManager.FLAG_MANAGED_CAN_ACCESS_PARENT)
            } catch (e: Exception) { }
            try {
                // The action activity ships DISABLED (manifest) so an
                // implicit order from the main profile cannot resolve
                // locally and fall into the main instance, where every
                // owner call is powerless. In here - the space - we
                // switch it ON, making this profile the only place the
                // orders can land.
                context.packageManager.setComponentEnabledSetting(
                    ComponentName(context.packageName, SecondSpaceActionActivity::class.java.name),
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP
                )
            } catch (e: Exception) { }
            dpm.setProfileName(admin, "Second Space")
            dpm.setProfileEnabled(admin)
            try {
                // Android gates some profile-owner powers (installing
                // existing apps, wiping) on the profile being AFFILIATED
                // with the device. Setting our affiliation id is the
                // documented lever a profile owner has for that.
                dpm.setAffiliationIds(admin, setOf("sovereign.secondspace"))
            } catch (e: Exception) { }
            try {
                val homeFilter = IntentFilter(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addCategory(Intent.CATEGORY_DEFAULT)
                }
                dpm.addPersistentPreferredActivity(
                    admin, homeFilter,
                    ComponentName(context.packageName, SecondSpaceHomeActivity::class.java.name)
                )
            } catch (e: Exception) { }
        } catch (e: Exception) { }
    }

    /** Profile-owner call - only works from the in-space instance. */
    fun installExisting(context: Context, pkg: String): Boolean =
        installExistingDetailed(context, pkg) == null

    /**
     * Same call, but returns WHY it failed (null = success) so the
     * in-space toast can show the real reason instead of a bare "failed".
     */
    fun installExistingDetailed(context: Context, pkg: String): String? = try {
        val ok = dpm(context).installExistingPackage(adminComponent(context), pkg)
        if (ok) null else "Android refused it (installExistingPackage returned false)"
    } catch (e: Exception) { "${e.javaClass.simpleName}: ${e.message}" }

    /**
     * Profile-owner call - removes the whole profile and its data.
     * Returns WHY it failed (null = wipe started) for the same reason:
     * a silent failure here once cost a whole debugging round.
     */
    fun wipeSpace(context: Context): String? = try {
        dpm(context).wipeData(0)
        null
    } catch (e: Exception) { "${e.javaClass.simpleName}: ${e.message}" }

    fun sendToSpace(context: Context, action: String, pkg: String? = null): Boolean {
        // IMPLICIT on purpose: an explicit component resolves in the
        // CALLING profile (main), where Sovereign is not the profile
        // owner and every action fails with a SecurityException. With
        // no component set, the intent resolves through the manifest
        // filter + cross-profile filter and lands IN the space.
        val intent = Intent(action).apply {
            setPackage(context.packageName)
            addCategory(Intent.CATEGORY_DEFAULT)
            if (pkg != null) putExtra(EXTRA_PKG, pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            recordResult(context, "Could not reach the space for $action: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }

    fun openSovereignInSpace(context: Context) {
        val handle = spaceHandle(context) ?: return
        try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            val activities = launcherApps.getActivityList(context.packageName, handle)
            // Land on Sovereign Space Home - the Sovereign-built front door
            // of the space - falling back to any Sovereign activity.
            val target = activities.firstOrNull {
                it.componentName.className == SecondSpaceHomeActivity::class.java.name
            } ?: activities.firstOrNull() ?: return
            launcherApps.startMainActivity(target.componentName, handle, null, null)
        } catch (e: Exception) { }
    }

    /** The main (parent) profile's handle, seen from inside the space. */
    fun parentHandle(context: Context): UserHandle? = try {
        val um = context.getSystemService(Context.USER_SERVICE) as UserManager
        val me = Process.myUserHandle()
        um.userProfiles.firstOrNull { it != me }
    } catch (e: Exception) { null }

    /**
     * The way OUT: jump from inside the space back to main-space Sovereign.
     * Returns false when the main instance could not be reached, so the UI
     * can fall back to telling the user about the launcher's profile tab.
     */
    fun openSovereignInMain(context: Context): Boolean {
        val handle = parentHandle(context) ?: return false
        return try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            val activities = launcherApps.getActivityList(context.packageName, handle)
            val first = activities.firstOrNull() ?: return false
            launcherApps.startMainActivity(first.componentName, handle, null, null)
            true
        } catch (e: Exception) { false }
    }

    /**
     * Profile-owner call - only works from the in-space instance. Hides or
     * unhides every app in the space except Sovereign itself (Sovereign
     * stays reachable so the space can always be turned back on). This is
     * the space's on/off switch: Android gives profile owners no API to
     * disable the whole profile, so off = its apps vanish from the
     * launcher, Shelter-style. Returns how many apps changed state.
     */
    fun setAllAppsHidden(context: Context, hidden: Boolean): Int {
        var changed = 0
        try {
            val dpm = dpm(context)
            val admin = adminComponent(context)
            val apps = context.packageManager.getInstalledApplications(0)
            for (app in apps) {
                if (app.packageName == context.packageName) continue
                try {
                    if (dpm.setApplicationHidden(admin, app.packageName, hidden)) changed++
                } catch (e: Exception) { }
            }
        } catch (e: Exception) { }
        return changed
    }
}

@Composable
fun SecondSpaceCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val inSpace = remember { SecondSpace.runningInSpace(context) }
    LaunchedEffect(inSpace) {
        // Spaces created by older builds re-register here, so new
        // main-to-space actions (freeze/unfreeze) and the Space Home
        // preference reach spaces that already exist.
        if (inSpace) SecondSpace.ensureSpaceSetup(context)
    }
    var spaceExists by remember { mutableStateOf(false) }
    var oursInSpace by remember { mutableStateOf(false) }
    var storageText by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var spaceOn by remember { mutableStateOf(true) }
    var cloneApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var showCloneList by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        spaceExists = SecondSpace.spaceHandle(context) != null
        oursInSpace = SecondSpace.sovereignInSpace(context)
        scope.launch {
            val idLine = withContext(Dispatchers.IO) {
                RootShell.execute("pm list users")
            }
            val managedId = Regex("UserInfo\\{(\\d+):[^}]*\\}").findAll(idLine)
                .mapNotNull { m ->
                    val id = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                    if (id == 0) null else id
                }.firstOrNull()
            if (managedId != null) {
                val du = withContext(Dispatchers.IO) {
                    RootShell.execute("du -sh /data/user/$managedId 2>/dev/null | cut -f1")
                }
                storageText = if (du.isNotBlank() && !du.startsWith("Error")) du.trim() else ""
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    if (inSpace) {
        InfoCard("Second Space") {
            Text(
                "You are in Second Space. Everything here - apps, accounts, files - lives in the space, separate from your main phone.",
                color = Color(0xFFF59E0B), fontSize = 13.sp, fontWeight = FontWeight.Bold
            )
            val last = remember { SecondSpace.lastResult(context) }
            if (!last.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Last space action: $last",
                    color = if (last.contains("failed")) Color(0xFFEF4444) else Color(0xFF22C55E),
                    fontSize = 12.sp
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    if (!SecondSpace.openSovereignInMain(context)) {
                        Toast.makeText(context, "Couldn't reach Main Space from here - use your launcher's Second Space tab.", Toast.LENGTH_LONG).show()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White)
            ) { Text("Exit to Main Space", fontWeight = FontWeight.Bold) }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Or use the app switcher or your launcher's profile tab.",
                color = Color(0xFF9CA3AF), fontSize = 12.sp
            )
        }
        return
    }

    InfoCard("Second Space") {
        Text(
            "A second phone inside your phone: its own apps, accounts, files and lock, kept apart from your main space. Hand the phone over without handing over your life. No root needed, and deleting the space removes only the space.",
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        StatusRow("Space", if (spaceExists) "Created" else "Not created yet", spaceExists)
        if (spaceExists) {
            StatusRow("Sovereign inside", if (oursInSpace) "Yes" else "Not detected", oursInSpace)
            if (storageText.isNotBlank()) {
                StatusRow("Space storage", storageText, true)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        if (!spaceExists) {
            Button(
                onClick = {
                    try {
                        context.startActivity(SecondSpace.provisionIntent(context))
                        note = "Follow the system screens to finish creating the space, then come back here."
                    } catch (e: Exception) {
                        note = "Android refused the setup: ${e.message}"
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White)
            ) { Text("Create Second Space", fontWeight = FontWeight.Bold) }
        } else {
            Row(modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { SecondSpace.openSovereignInSpace(context) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White)
                ) { Text("Open", fontWeight = FontWeight.Bold) }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Space on/off",
                    color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = spaceOn,
                    onCheckedChange = { on ->
                        spaceOn = on
                        val sent = SecondSpace.sendToSpace(
                            context,
                            if (on) SecondSpace.ACTION_UNFREEZE else SecondSpace.ACTION_FREEZE
                        )
                        note = if (!sent) "Couldn't reach the space - open it once, then try again."
                        else if (on) "Space on - its apps are back."
                        else "Space off - its apps are hidden until you turn it back on. Sovereign stays reachable inside so you can always get back in."
                    }
                )
            }
            Text(
                "Off hides every app in the space from the launcher. Nothing is deleted.",
                color = Color(0xFF9CA3AF), fontSize = 11.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    if (!showCloneList) {
                        scope.launch {
                            val pm = context.packageManager
                            val apps = withContext(Dispatchers.IO) {
                                pm.getInstalledApplications(0)
                                    .filter { (it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 }
                                    .filter { it.packageName != context.packageName }
                                    .map { it.packageName to pm.getApplicationLabel(it).toString() }
                                    .sortedBy { it.second.lowercase() }
                            }
                            cloneApps = apps
                            showCloneList = true
                        }
                    } else {
                        showCloneList = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
            ) { Text(if (showCloneList) "Hide apps" else "Add apps from Main Space", fontWeight = FontWeight.Bold) }
            if (showCloneList) {
                Spacer(modifier = Modifier.height(6.dp))
                cloneApps.take(60).forEach { (pkg, label) ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Button(
                            onClick = {
                                val sent = SecondSpace.sendToSpace(context, SecondSpace.ACTION_CLONE, pkg)
                                note = if (sent) "Sent $label to the space - watch for its toast there."
                                else "Couldn't reach the space - open it once, then try again."
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
                        ) { Text("Clone", fontSize = 11.sp) }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }
                if (cloneApps.size > 60) {
                    Text("Showing the first 60 apps.", color = Color(0xFF9CA3AF), fontSize = 11.sp)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (confirmDelete) {
                Text(
                    "Delete Second Space for good? Every app, account and file inside it goes. Your main space is not touched.",
                    color = Color(0xFFEF4444), fontSize = 12.sp, fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            val sent = SecondSpace.sendToSpace(context, SecondSpace.ACTION_WIPE)
                            confirmDelete = false
                            note = if (sent) "Delete sent to the space."
                            else "Couldn't reach the space - open it once, then try again."
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White)
                    ) { Text("Delete it", fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = { confirmDelete = false },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
                    ) { Text("Keep it", fontWeight = FontWeight.Bold) }
                }
            } else {
                Button(
                    onClick = { confirmDelete = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color(0xFFEF4444))
                ) { Text("Delete Second Space", fontWeight = FontWeight.Bold) }
            }
        }
        if (note != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(note!!, color = Color(0xFF9CA3AF), fontSize = 11.sp)
        }
        val mainLast = remember { SecondSpace.lastResult(context) }
        if (!mainLast.isNullOrBlank() && mainLast.contains("MAIN profile")) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Delivery problem: $mainLast",
                color = Color(0xFFEF4444), fontSize = 11.sp
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Button(
            onClick = { refresh() },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
        ) { Text("Refresh", fontSize = 12.sp) }
    }
}

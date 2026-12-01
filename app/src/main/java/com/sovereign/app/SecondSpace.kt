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
        // Runs INSIDE the new profile, as its profile owner: allow the main
        // instance to send clone/wipe requests across, and name the profile.
        try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = ComponentName(context, SecondSpaceAdminReceiver::class.java)
            val filter = IntentFilter().apply {
                addAction(SecondSpace.ACTION_CLONE)
                addAction(SecondSpace.ACTION_WIPE)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addCrossProfileIntentFilter(admin, filter, DevicePolicyManager.FLAG_PARENT_CAN_ACCESS_MANAGED)
            dpm.setProfileName(admin, "Second Space")
            dpm.setProfileEnabled(admin)
        } catch (e: Exception) { }
    }
}

class SecondSpaceActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Runs INSIDE the space (reached by a cross-profile intent from the
        // main instance). Acts as profile owner, reports by toast, leaves.
        try {
            when (intent?.action) {
                SecondSpace.ACTION_CLONE -> {
                    val pkg = intent.getStringExtra(SecondSpace.EXTRA_PKG)
                    if (pkg != null) {
                        val ok = SecondSpace.installExisting(this, pkg)
                        Toast.makeText(
                            this,
                            if (ok) "Cloned into Second Space" else "Clone failed for $pkg",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                SecondSpace.ACTION_WIPE -> {
                    Toast.makeText(this, "Deleting Second Space...", Toast.LENGTH_SHORT).show()
                    SecondSpace.wipeSpace(this)
                }
            }
        } catch (e: Exception) { }
        finish()
    }
}

object SecondSpace {
    const val ACTION_CLONE = "com.sovereign.app.SECONDSPACE_CLONE"
    const val ACTION_WIPE = "com.sovereign.app.SECONDSPACE_WIPE"
    const val EXTRA_PKG = "pkg"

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

    /** Profile-owner call - only works from the in-space instance. */
    fun installExisting(context: Context, pkg: String): Boolean = try {
        dpm(context).installExistingPackage(adminComponent(context), pkg)
    } catch (e: Exception) { false }

    /** Profile-owner call - removes the whole profile and its data. */
    fun wipeSpace(context: Context) {
        try {
            dpm(context).wipeData(0)
        } catch (e: Exception) { }
    }

    fun sendToSpace(context: Context, action: String, pkg: String? = null) {
        val intent = Intent(action).apply {
            component = ComponentName(context.packageName, SecondSpaceActionActivity::class.java.name)
            addCategory(Intent.CATEGORY_DEFAULT)
            if (pkg != null) putExtra(EXTRA_PKG, pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun openSovereignInSpace(context: Context) {
        val handle = spaceHandle(context) ?: return
        try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            val activities = launcherApps.getActivityList(context.packageName, handle)
            val first = activities.firstOrNull() ?: return
            launcherApps.startMainActivity(first.componentName, handle, null, null)
        } catch (e: Exception) { }
    }
}

@Composable
fun SecondSpaceCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val inSpace = remember { SecondSpace.runningInSpace(context) }
    var spaceExists by remember { mutableStateOf(false) }
    var oursInSpace by remember { mutableStateOf(false) }
    var storageText by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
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
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "Use the app switcher or your launcher's profile tab to get back to Main Space.",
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
                                SecondSpace.sendToSpace(context, SecondSpace.ACTION_CLONE, pkg)
                                note = "Sent $label to the space - watch for its toast there."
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
                            SecondSpace.sendToSpace(context, SecondSpace.ACTION_WIPE)
                            confirmDelete = false
                            note = "Delete sent to the space."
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
        Spacer(modifier = Modifier.height(6.dp))
        Button(
            onClick = { refresh() },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
        ) { Text("Refresh", fontSize = 12.sp) }
    }
}

package com.sovereign.app

import android.app.Activity
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.content.pm.CrossProfileApps
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import kotlinx.coroutines.delay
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

open class SecondSpaceActionActivity : Activity() {

    /**
     * The order a command-door subclass stands for. The plain action
     * activity leaves this null and takes its order from the intent.
     */
    open val commandAction: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Runs INSIDE the space (reached by a cross-profile delivery from
        // the main instance). Acts as profile owner, reports by toast,
        // leaves. Two delivery shapes land here: an intent carrying one
        // of the SECONDSPACE_* actions, or a startMainActivity launch of
        // a command door - in that shape the intent's action is MAIN and
        // the DOOR ITSELF (commandAction) is the order.
        val deliveredAction = commandAction ?: intent?.action
        Log.i("SovereignSpace", "action delivered in this profile: $deliveredAction")
        // Guard: if a delivery ever lands in the MAIN profile instead,
        // the owner-only calls below would all throw - say so on record.
        if (!SecondSpace.runningInSpace(this)) {
            SecondSpace.recordResult(this, "Action $deliveredAction arrived in the MAIN profile, not the space - cross-profile delivery failed.")
            finish()
            return
        }
        try {
            when (deliveredAction) {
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
                    Log.i("SovereignSpace", "freeze applied in space: $n apps hidden")
                    SecondSpace.recordResult(this, "Space off - $n apps hidden.")
                    Toast.makeText(this, "Second Space off - $n apps hidden", Toast.LENGTH_SHORT).show()
                }
                SecondSpace.ACTION_UNFREEZE -> {
                    val n = SecondSpace.setAllAppsHidden(this, false)
                    Log.i("SovereignSpace", "unfreeze applied in space: $n apps back")
                    SecondSpace.recordResult(this, "Space on - $n apps back.")
                    Toast.makeText(this, "Second Space on - $n apps back", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: Exception) { }
        finish()
    }
}

/**
 * Command door for "space off". A real activity, not an alias: the
 * platform rewrites an alias's component to its target on delivery,
 * which would erase which order arrived (proven on device Dec 8, 2026 -
 * the alias build delivered the start and executed nothing). A
 * subclass's identity survives delivery untouched.
 */
class SecondSpaceFreezeActivity : SecondSpaceActionActivity() {
    override val commandAction: String = SecondSpace.ACTION_FREEZE
}

/** Command door for "space on" - see SecondSpaceFreezeActivity. */
class SecondSpaceUnfreezeActivity : SecondSpaceActionActivity() {
    override val commandAction: String = SecondSpace.ACTION_UNFREEZE
}

object SecondSpace {
    const val ACTION_CLONE = "com.sovereign.app.SECONDSPACE_CLONE"
    const val ACTION_WIPE = "com.sovereign.app.SECONDSPACE_WIPE"
    const val ACTION_FREEZE = "com.sovereign.app.SECONDSPACE_FREEZE"
    const val ACTION_UNFREEZE = "com.sovereign.app.SECONDSPACE_UNFREEZE"
    const val EXTRA_PKG = "pkg"

    /**
     * The startMainActivity command doors (SecondSpaceActionActivity
     * subclasses in the manifest). startMainActivity carries no extras,
     * so for the two payload-free orders the door's identity is the
     * order. Enabled only inside the space, like the action activity.
     */
    const val FREEZE_DOOR = "com.sovereign.app.SecondSpaceFreezeActivity"
    const val UNFREEZE_DOOR = "com.sovereign.app.SecondSpaceUnfreezeActivity"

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

    /**
     * The last ensureSpaceSetup run, step by step, kept in this profile's
     * own prefs and mirrored to logcat - so a dead bridge can be diagnosed
     * from evidence instead of guessed at (the Dec 8 round's lesson).
     */
    fun recordSetup(context: Context, text: String) {
        Log.i("SovereignSpace", "setup: $text")
        try {
            context.getSharedPreferences("second_space_local", Context.MODE_PRIVATE)
                .edit().putString("setup_report", text).apply()
        } catch (e: Exception) { }
    }

    fun setupReport(context: Context): String? = try {
        context.getSharedPreferences("second_space_local", Context.MODE_PRIVATE)
            .getString("setup_report", null)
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
        val dpm = dpm(context)
        val admin = adminComponent(context)
        val steps = mutableListOf<String>()
        // Every step stands alone: an earlier build kept several of these
        // under one shared try/catch, so the first failure silently ate
        // every later step - and with them, the whole bridge. Each step
        // now reports its own outcome into the setup report.
        fun step(name: String, block: () -> String) {
            try {
                steps += "$name: ${block()}"
            } catch (e: Exception) {
                steps += "$name: FAILED ${e.javaClass.simpleName}: ${e.message}"
            }
        }
        step("action filters") {
            val filter = IntentFilter().apply {
                addAction(ACTION_CLONE)
                addAction(ACTION_WIPE)
                addAction(ACTION_FREEZE)
                addAction(ACTION_UNFREEZE)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addCrossProfileIntentFilter(admin, filter, DevicePolicyManager.FLAG_PARENT_CAN_ACCESS_MANAGED)
            "registered"
        }
        step("exit filter") {
            // Kept for older builds: an ACTION_MAIN cross-profile filter
            // for the managed-to-parent direction. Current builds leave
            // through CrossProfileApps instead (see openSovereignInMain),
            // which does not depend on intent resolution at all.
            val exitFilter = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addCrossProfileIntentFilter(admin, exitFilter, DevicePolicyManager.FLAG_MANAGED_CAN_ACCESS_PARENT)
            "registered"
        }
        step("cross-profile packages") {
            // The key that unlocks CrossProfileApps: as profile owner we
            // name Sovereign itself a cross-profile package, which grants
            // it INTERACT_ACROSS_PROFILES in the parent. Without this,
            // the platform's cross-profile channel refuses both ways.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                dpm.setCrossProfilePackages(admin, setOf(context.packageName))
                "set"
            } else {
                "skipped (Android < 11)"
            }
        }
        step("action activity") {
            // The action activity ships DISABLED (manifest) so an order
            // from the main profile cannot resolve locally and fall into
            // the main instance, where every owner call is powerless. In
            // here - the space - we switch it ON, making this profile the
            // only place the orders can land. The two command aliases get
            // the same treatment. Read back to prove it.
            val pm = context.packageManager
            val component = ComponentName(context.packageName, SecondSpaceActionActivity::class.java.name)
            pm.setComponentEnabledSetting(
                component,
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                android.content.pm.PackageManager.DONT_KILL_APP
            )
            for (door in listOf(FREEZE_DOOR, UNFREEZE_DOOR)) {
                pm.setComponentEnabledSetting(
                    ComponentName(context.packageName, door),
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP
                )
            }
            // Space Home gets the same treatment: it ships DISABLED in
            // the manifest so the main profile's app list never shows a
            // stray "Second Space" entry (founder report Dec 9, 2026 -
            // it sat in his drawer next to Sovereign itself). In here
            // it is the space's home screen, so switch it on. For a
            // space created before this change, the first in-space
            // Sovereign open runs this setup and heals it.
            val home = ComponentName(context.packageName, SecondSpaceHomeActivity::class.java.name)
            pm.setComponentEnabledSetting(
                home,
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                android.content.pm.PackageManager.DONT_KILL_APP
            )
            "enabled state now ${pm.getComponentEnabledSetting(component)}"
        }
        step("profile name") {
            dpm.setProfileName(admin, "Second Space")
            "set"
        }
        step("profile enabled") {
            dpm.setProfileEnabled(admin)
            "set"
        }
        step("affiliation ids") {
            // Android gates some profile-owner powers (installing
            // existing apps, wiping) on the profile being AFFILIATED
            // with the device. Setting our affiliation id is the
            // documented lever a profile owner has for that.
            dpm.setAffiliationIds(admin, setOf("sovereign.secondspace"))
            "set"
        }
        step("space home preference") {
            val homeFilter = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addPersistentPreferredActivity(
                admin, homeFilter,
                ComponentName(context.packageName, SecondSpaceHomeActivity::class.java.name)
            )
            "set"
        }
        step("app census") {
            // Every app in the space's real app universe (see
            // spaceAppUniverse), with an H marker on the ones the
            // profile owner currently has hidden. Written for the
            // Dec 8, 2026 bridge round: the freeze/unfreeze pair
            // disagreed with the launcher's view of the space, and
            // this census is how the next diagnosis sees the truth
            // instead of guessing.
            spaceAppUniverse(context).map { pkg ->
                val isHidden = try {
                    dpm.isApplicationHidden(admin, pkg)
                } catch (e: Exception) { false }
                pkg + if (isHidden) ":H" else ""
            }.sorted().joinToString(",")
        }
        recordSetup(context, steps.joinToString(" · "))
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
        // First try: CrossProfileApps, the platform's sanctioned channel
        // for starting an activity in a sibling profile. It demands an
        // EXPLICIT component and starts that component in the TARGET
        // profile - which is exactly what the bridge needs, because the
        // action activity is enabled only in the space. (A plain
        // startActivity with an explicit component would resolve in THIS
        // profile, where the activity is disabled on purpose and every
        // owner call is powerless.) The channel needs the
        // INTERACT_ACROSS_PROFILES grant, which the space's own setup
        // arranges (setCrossProfilePackages in ensureSpaceSetup) - so if
        // this path refuses, opening the space once heals it.
        var crossProfileError: String? = null
        val handle = spaceHandle(context)
        val activity = context as? Activity
        if (handle != null && activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val cpa = context.getSystemService(CrossProfileApps::class.java)
                if (cpa != null && cpa.targetUserProfiles.contains(handle)) {
                    val intent = Intent(action).apply {
                        component = ComponentName(
                            context.packageName, SecondSpaceActionActivity::class.java.name
                        )
                        if (pkg != null) putExtra(EXTRA_PKG, pkg)
                    }
                    cpa.startActivity(intent, handle, activity)
                    Log.i("SovereignSpace", "sent $action via CrossProfileApps")
                    return true
                }
                crossProfileError = "space not among CrossProfileApps target profiles"
            } catch (e: Exception) {
                crossProfileError = "${e.javaClass.simpleName}: ${e.message}"
            }
        }
        // Second try, for the two payload-free orders: the command
        // doors via LauncherApps.startMainActivity - the route Open
        // uses to start Space Home in the space, which CREATES the
        // activity over there. It needs no INTERACT_ACROSS_PROFILES
        // grant. (CrossProfileApps.startMainActivity was tried first
        // for this and is kept as the fallback: on this build it only
        // brings the space's existing task forward - result
        // TASK_TO_FRONT - and a NEW door activity never runs. Proven on
        // device Dec 8, 2026.) The door carries no extras, so this
        // covers freeze and unfreeze only; clone (which carries a
        // package) and wipe ride the intent routes above and below.
        if ((action == ACTION_FREEZE || action == ACTION_UNFREEZE) && handle != null) {
            val door = ComponentName(
                context.packageName,
                if (action == ACTION_FREEZE) FREEZE_DOOR else UNFREEZE_DOOR
            )
            try {
                val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
                launcherApps.startMainActivity(door, handle, null, null)
                Log.i("SovereignSpace", "sent $action via LauncherApps door")
                return true
            } catch (e: Exception) {
                crossProfileError = (crossProfileError?.plus(" · ") ?: "") +
                    "door: ${e.javaClass.simpleName}: ${e.message}"
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    val cpa = context.getSystemService(CrossProfileApps::class.java)
                    if (cpa != null && cpa.targetUserProfiles.contains(handle)) {
                        cpa.startMainActivity(door, handle)
                        Log.i("SovereignSpace", "sent $action via CrossProfileApps startMainActivity door")
                        return true
                    }
                } catch (e: Exception) {
                    crossProfileError = (crossProfileError?.plus(" · ") ?: "") +
                        "door-cpa: ${e.javaClass.simpleName}: ${e.message}"
                }
            }
        }
        // Legacy path: an implicit intent, carried across by the
        // cross-profile intent filters. That is how the bridge was
        // originally built, and on current Android builds the filters no
        // longer carry it (proven on device Dec 8, 2026:
        // ActivityNotFoundException even though the receiver was enabled
        // in the space and the filters registered) - kept only so older
        // builds still get their chance.
        val intent = Intent(action).apply {
            setPackage(context.packageName)
            addCategory(Intent.CATEGORY_DEFAULT)
            if (pkg != null) putExtra(EXTRA_PKG, pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            Log.i("SovereignSpace", "sent $action via legacy implicit intent")
            true
        } catch (e: Exception) {
            recordResult(
                context,
                "Could not reach the space for $action: ${e.javaClass.simpleName}: ${e.message}" +
                    (crossProfileError?.let { " (CrossProfileApps said: $it)" } ?: "")
            )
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
     *
     * The route is CrossProfileApps - the platform's sanctioned channel
     * for an app inside a managed profile to start an activity in the
     * parent profile. The old LauncherApps route is refused outright by
     * current Android builds ("Accessing other profiles/users from
     * managed profile is no longer allowed", LauncherAppsService log,
     * proven on device Dec 8, 2026), so it stays only as a last-resort
     * fallback for older builds. As the space's profile owner, Sovereign
     * is entitled to the CrossProfileApps channel.
     */
    fun openSovereignInMain(context: Context): Boolean {
        val handle = parentHandle(context) ?: return false
        val activity = context as? Activity
        // startMainActivity first: it is the route the profile owner is
        // entitled to, and the one proven on device (Dec 8, 2026). The
        // arbitrary-intent variant below demands INTERACT_ACROSS_PROFILES
        // in THIS profile, which the cross-profile-packages grant does
        // not confer on the managed side - it stays as a second chance
        // for builds where the grant lands differently.
        if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val cpa = context.getSystemService(CrossProfileApps::class.java)
                if (cpa != null && cpa.targetUserProfiles.contains(handle)) {
                    cpa.startMainActivity(
                        ComponentName(context.packageName, MainActivity::class.java.name),
                        handle
                    )
                    Log.i("SovereignSpace", "exit via CrossProfileApps startMainActivity")
                    return true
                }
            } catch (e: Exception) {
                Log.w("SovereignSpace", "exit startMainActivity failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val cpa = context.getSystemService(CrossProfileApps::class.java)
                if (cpa != null && cpa.targetUserProfiles.contains(handle)) {
                    val intent = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    cpa.startActivity(intent, handle, activity)
                    Log.i("SovereignSpace", "exit via CrossProfileApps intent")
                    return true
                }
            } catch (e: Exception) {
                Log.w("SovereignSpace", "exit intent failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        return try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            val activities = launcherApps.getActivityList(context.packageName, handle)
            val first = activities.firstOrNull() ?: return false
            launcherApps.startMainActivity(first.componentName, handle, null, null)
            true
        } catch (e: Exception) { false }
    }

    /**
     * Whether Android currently lets this profile's Sovereign use the
     * CrossProfileApps channel. On current builds the channel is gated
     * on the INTERACT_ACROSS_PROFILES grant: the profile-owner
     * designation (setCrossProfilePackages) makes Sovereign ELIGIBLE,
     * but the grant itself is the user's to give, once, through the
     * system consent screen below. (Proven on device Dec 8, 2026: the
     * designation alone left the channel refusing with a
     * SecurityException.)
     */
    fun canInteractAcrossProfiles(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                context.getSystemService(CrossProfileApps::class.java)
                    ?.canInteractAcrossProfiles() == true
            } catch (e: Exception) { false }
        } else {
            false
        }

    /** The system consent screen that grants cross-profile interaction. */
    fun interactRequestIntent(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                context.getSystemService(CrossProfileApps::class.java)
                    ?.createRequestInteractAcrossProfilesIntent()
            } catch (e: Exception) { null }
        } else {
            null
        }

    /**
     * Packages with a launchable activity inside the space, read from the
     * main instance through LauncherApps. Main-to-space queries are
     * allowed - it is only the reverse direction current builds refuse.
     */
    fun spaceLaunchablePackages(context: Context): Set<String> {
        val handle = spaceHandle(context) ?: return emptySet()
        return try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            launcherApps.getActivityList(null, handle)
                .map { it.componentName.packageName }
                .toSet()
        } catch (e: Exception) { emptySet() }
    }

    /**
     * Pure read-back rule, unit-tested: the space counts as ON when any
     * app other than Sovereign itself is launchable inside it. Freezing
     * hides every other app while Sovereign always stays reachable, so a
     * fully frozen space reads as exactly {own package}. The card's
     * switch trusts this read-back, never the tap alone.
     */
    fun spaceAppearsOn(launchable: Set<String>, ownPackage: String): Boolean =
        launchable.any { it != ownPackage }

    /**
     * The standard apps a space is provisioned with. The unfreeze
     * restores these BY NAME (see unfreezeTargets): hidden apps are
     * invisible to in-profile enumeration, so an app hidden by an
     * older build - one whose freeze predates the freeze journal -
     * appears in neither the journal nor the enumerated universe and
     * could never be restored by enumeration alone.
     * setApplicationHidden works by package name and needs no
     * enumeration, so naming the provisioned set is the heal. This
     * also future-proofs the unfreeze against any app an older build
     * ever hides.
     */
    val STANDARD_SPACE_PACKAGES: Set<String> = setOf(
        "com.android.vending",
        "com.google.android.contacts",
        "com.google.android.documentsui",
        "com.google.android.gms",
    )

    /**
     * Pure unfreeze target rule, unit-tested: the freeze journal,
     * plus every enumerated app the owner currently has hidden, plus
     * the space's standard provisioned set and Sovereign itself -
     * restored by name, because hidden apps cannot be enumerated.
     * Per-package failures are ignored at apply time, so a standard
     * package absent on another device never breaks the unfreeze.
     */
    fun unfreezeTargets(
        journal: Set<String>,
        enumeratedHidden: Set<String>,
        ownPackage: String,
    ): Set<String> =
        (journal + enumeratedHidden + STANDARD_SPACE_PACKAGES + ownPackage).toSortedSet()

    /**
     * Profile-owner call - only works from the in-space instance. Hides or
     * unhides every app in the space except Sovereign itself (Sovereign
     * stays reachable so the space can always be turned back on). This is
     * the space's on/off switch: Android gives profile owners no API to
     * disable the whole profile, so off = its apps vanish from the
     * launcher, Shelter-style. Returns how many apps changed state.
     */
    /**
     * The space's real app universe, from the in-space instance: every
     * package with a launchable activity in this profile (LauncherApps -
     * the same list Space Home shows) UNION every installed application
     * PackageManager will name. Neither source alone is the truth on
     * current builds (proven on device Dec 8, 2026: the installed-apps
     * query returned only Sovereign plus nine system packages, while
     * the space's actual apps - Contacts, Files, Play Store - are
     * visible to LauncherApps but absent from that query, so a
     * freeze/unfreeze built on the query alone never touched them).
     */
    fun spaceAppUniverse(context: Context): Set<String> {
        val fromPm = try {
            context.packageManager.getInstalledApplications(
                android.content.pm.PackageManager.MATCH_ALL
            ).map { it.packageName }
        } catch (e: Exception) { emptyList() }
        val fromLauncher = try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            launcherApps.getActivityList(null, android.os.Process.myUserHandle())
                .map { it.componentName.packageName }
        } catch (e: Exception) { emptyList() }
        return (fromPm + fromLauncher).toSet()
    }

    fun setAllAppsHidden(context: Context, hidden: Boolean): Int {
        var changed = 0
        try {
            val dpm = dpm(context)
            val admin = adminComponent(context)
            val universe = spaceAppUniverse(context)
            val prefs = context.getSharedPreferences("second_space_local", Context.MODE_PRIVATE)
            if (hidden) {
                // Journal exactly what this freeze hides. The unfreeze
                // restores the journal rather than trusting a fresh
                // enumeration: package queries from inside a profile do
                // not reliably surface the apps the freeze hid (proven
                // on device Dec 8, 2026 - two unfreeze runs each
                // restored the same 5-app subset and left the space's
                // real apps hidden), so symmetry has to come from the
                // record the freeze itself leaves behind.
                val journal = sortedSetOf<String>()
                for (pkg in universe) {
                    if (pkg == context.packageName) continue
                    // Journal the full hidden set after this freeze,
                    // including apps that were already hidden (an older
                    // build's freeze, say) - the unfreeze owes the user
                    // every one of them back.
                    val wasHidden = try {
                        dpm.isApplicationHidden(admin, pkg)
                    } catch (e: Exception) { false }
                    val changedNow = try {
                        dpm.setApplicationHidden(admin, pkg, true)
                    } catch (e: Exception) { false }
                    if (changedNow) changed++
                    if (wasHidden || changedNow) journal += pkg
                }
                prefs.edit().putStringSet("hidden_journal", journal).apply()
                Log.i("SovereignSpace", "freeze hid $changed of ${universe.size} in universe: $journal")
            } else {
                // Targets: the freeze's journal, plus every enumerated
                // app the owner currently has hidden (asked one by one -
                // the census truth, not the enumeration's word for it),
                // plus the standard provisioned set restored by name -
                // hidden apps are invisible to enumeration, so a freeze
                // from an older build (pre-journal) leaves apps no
                // enumeration can find; naming them is the only way
                // back. See unfreezeTargets.
                val journal = prefs.getStringSet("hidden_journal", emptySet()) ?: emptySet()
                val enumeratedHidden = sortedSetOf<String>()
                for (pkg in universe) {
                    if (pkg == context.packageName) continue
                    val isHidden = try {
                        dpm.isApplicationHidden(admin, pkg)
                    } catch (e: Exception) { false }
                    if (isHidden) enumeratedHidden += pkg
                }
                val targets = unfreezeTargets(journal, enumeratedHidden, context.packageName)
                for (pkg in targets) {
                    // No skip for our own package here: unhiding is
                    // one-directional (false can only restore), and the
                    // by-name set includes Sovereign itself.
                    try {
                        if (dpm.setApplicationHidden(admin, pkg, false)) changed++
                    } catch (e: Exception) { }
                }
                prefs.edit().remove("hidden_journal").apply()
                Log.i("SovereignSpace", "unfreeze restored $changed of ${targets.size} targets (journal=${journal.size}, universe=${universe.size})")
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
    var crossProfileAllowed by remember { mutableStateOf(true) }
    var storageText by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var spaceOn by remember { mutableStateOf(true) }
    var cloneApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var showCloneList by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var shizukuReady by remember { mutableStateOf(false) }
    var shizukuBinder by remember { mutableStateOf(false) }
    var spacePkgs by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun refresh() {
        spaceExists = SecondSpace.spaceHandle(context) != null
        oursInSpace = SecondSpace.sovereignInSpace(context)
        crossProfileAllowed = SecondSpace.canInteractAcrossProfiles(context)
        shizukuBinder = SecondSpaceShizuku.binderAlive()
        shizukuReady = SecondSpaceShizuku.hasAccess()
        if (spaceExists && shizukuReady) {
            scope.launch {
                spacePkgs = withContext(Dispatchers.IO) { SecondSpaceShizuku.spacePackages() }
            }
        }
        if (spaceExists) {
            // The switch state comes from the space itself, not from the
            // last tap: frozen spaces hide every app but Sovereign, so
            // the launchable set says plainly whether the space is on.
            spaceOn = SecondSpace.spaceAppearsOn(
                SecondSpace.spaceLaunchablePackages(context), context.packageName
            )
        }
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

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { refresh() }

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
            val setup = remember { SecondSpace.setupReport(context) }
            if (!setup.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Space setup: $setup",
                    color = Color(0xFF9CA3AF), fontSize = 11.sp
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

    InfoCard("Second Space (Shizuku)") {
        Text(
            "A second phone inside your phone: its own apps, accounts, files and lock, kept apart from your main space. Hand the phone over without handing over your life. This edition runs on the Shizuku lane - no root needed - and deleting the space removes only the space.",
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
                    onClick = {
                        // The Parallel Space shape (founder, Dec 9, 2026):
                        // Open shows the space's app list INSIDE this
                        // app - not a jump into the in-space Sovereign,
                        // which reads as just a clone of the app.
                        try {
                            context.startActivity(Intent(context, SecondSpaceListActivity::class.java))
                        } catch (e: Exception) {
                            note = "Couldn't open the space's app list: ${e.message}"
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White)
                ) { Text("Open", fontWeight = FontWeight.Bold) }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = { SecondSpace.openSovereignInSpace(context) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
            ) { Text("Enter the space itself", fontSize = 12.sp) }
            if (shizukuReady) {
                Spacer(modifier = Modifier.height(8.dp))
                StatusRow("Shizuku lane", "Connected - Clone and Delete run directly", true)
            } else if (shizukuBinder) {
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        SecondSpaceShizuku.requestAccess()
                        note = "Approve Sovereign in the Shizuku prompt, then tap Refresh. With the Shizuku lane live, Clone and Delete run directly - no cross-profile permission needed."
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
                ) { Text("Grant Shizuku access", fontWeight = FontWeight.Bold) }
            }
            if (!crossProfileAllowed) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    "One thing stands between this card and the space: Android's cross-profile permission. The space already named Sovereign eligible - the final OK is yours, once, on Android's own screen.",
                    color = Color(0xFFF59E0B), fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    onClick = {
                        val intent = SecondSpace.interactRequestIntent(context)
                        if (intent != null) {
                            consentLauncher.launch(intent)
                        } else {
                            note = if (shizukuReady) {
                                "Android won't offer the permission screen on this build - and it doesn't matter here: Clone and Delete run through the Shizuku lane."
                            } else {
                                "Android won't offer the permission screen on this build. The on/off switch works without it - cloning and delete are the parts that wait on that permission."
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
                ) { Text("Allow cross-profile control", fontWeight = FontWeight.Bold) }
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
                        if (!sent) {
                            note = "Couldn't reach the space - open it once, then try again."
                            refresh()
                        } else {
                            note = if (on) "Space on - its apps are back."
                            else "Space off - its apps are hidden until you turn it back on. Sovereign stays reachable inside so you can always get back in."
                            // Then let the space itself have the last
                            // word: re-read its real state and snap the
                            // switch to the truth if the order didn't
                            // land. The read-back can lag the order by
                            // a few seconds (the hide has to propagate
                            // into LauncherApps' view - a single 1.2 s
                            // check read a successful freeze as a
                            // failure on device Dec 8, 2026), so poll
                            // for a few seconds before believing a
                            // disagreement.
                            scope.launch {
                                var tries = 0
                                var agrees = false
                                while (tries < 5 && !agrees) {
                                    delay(1500)
                                    refresh()
                                    agrees = (spaceOn == on)
                                    tries++
                                }
                                if (!agrees) {
                                    note = "Couldn't reach the space - open it once, then try again."
                                }
                            }
                        }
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
                        if (shizukuReady && spacePkgs.contains(pkg)) {
                            Text("In space", color = Color(0xFF22C55E), fontSize = 11.sp)
                            Button(
                                onClick = {
                                    scope.launch {
                                        val err = withContext(Dispatchers.IO) { SecondSpaceShizuku.removeApp(pkg) }
                                        note = if (err == null) "Removed $label from Second Space (Shizuku lane). Its main-space copy is untouched."
                                        else "Remove of $label failed: $err"
                                        if (err == null) refresh()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
                            ) { Text("Remove", fontSize = 11.sp) }
                        } else {
                            Button(
                                onClick = {
                                    if (shizukuReady) {
                                        scope.launch {
                                            val err = withContext(Dispatchers.IO) { SecondSpaceShizuku.cloneApp(pkg) }
                                            note = if (err == null) "Cloned $label into Second Space (Shizuku lane)."
                                            else "Clone of $label failed: $err"
                                            if (err == null) refresh()
                                        }
                                    } else {
                                        val sent = SecondSpace.sendToSpace(context, SecondSpace.ACTION_CLONE, pkg)
                                        note = if (sent) "Sent $label to the space - watch for its toast there."
                                        else "Couldn't reach the space - open it once, then try again."
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
                            ) { Text("Clone", fontSize = 11.sp) }
                        }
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
                            if (shizukuReady) {
                                scope.launch {
                                    val err = withContext(Dispatchers.IO) { SecondSpaceShizuku.deleteSpace() }
                                    confirmDelete = false
                                    note = if (err == null) "Second Space deleted (Shizuku lane)."
                                    else "Delete failed: $err"
                                    refresh()
                                }
                            } else {
                                val sent = SecondSpace.sendToSpace(context, SecondSpace.ACTION_WIPE)
                                confirmDelete = false
                                note = if (sent) "Delete sent to the space."
                                else "Couldn't reach the space - open it once, then try again."
                            }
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

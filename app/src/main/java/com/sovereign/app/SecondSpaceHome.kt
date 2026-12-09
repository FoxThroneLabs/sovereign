package com.sovereign.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Sovereign Space Home: the Sovereign-built front door INSIDE Second
 * Space. Android's managed profile is the engine underneath - no app
 * replaces that without root, Shelter and Island ride it too - but this
 * is the face: entering the space lands here, with the space's own apps
 * in Sovereign's styling, one tap to open any of them, one tap back out
 * to Main Space, one tap into full Sovereign. The profile owner also
 * sets this as the space's home screen.
 */
class SecondSpaceHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!SecondSpace.runningInSpace(this)) {
            // Opened from the main profile by mistake: hand off to the
            // real app and leave - the space's home is not a main door.
            try {
                startActivity(Intent(this, MainActivity::class.java))
            } catch (e: Exception) { }
            finish()
            return
        }
        SecondSpace.ensureSpaceSetup(this)
        setContent { SpaceHomeScreen(this) }
    }
}

private data class SpaceApp(val label: String, val component: ComponentName)

private fun loadSpaceApps(context: Context): List<SpaceApp> {
    return try {
        val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
        val me = Process.myUserHandle()
        launcherApps.getActivityList(null, me)
            .filter { it.componentName.className != SecondSpaceHomeActivity::class.java.name }
            // The command doors are doors, not apps - keep them out of
            // the space's app list.
            .filter {
                it.componentName.className != SecondSpace.FREEZE_DOOR &&
                    it.componentName.className != SecondSpace.UNFREEZE_DOOR
            }
            .map { info ->
                SpaceApp(
                    info.label?.toString() ?: info.applicationInfo.packageName,
                    info.componentName
                )
            }
            .distinctBy { it.component.packageName }
            .sortedBy { it.label.lowercase() }
    } catch (e: Exception) { emptyList() }
}

@Composable
private fun SpaceHomeScreen(activity: SecondSpaceHomeActivity) {
    var apps by remember { mutableStateOf<List<SpaceApp>>(emptyList()) }
    LaunchedEffect(Unit) { apps = loadSpaceApps(activity) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B10))
            .statusBarsPadding()
            .padding(20.dp)
    ) {
        Text("Second Space", color = sovereignAccent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(
            "Sovereign's space inside your phone. Everything here stays here.",
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(14.dp))
        Button(
            onClick = {
                if (!SecondSpace.openSovereignInMain(activity)) {
                    Toast.makeText(
                        activity,
                        "Couldn't reach Main Space from here - use your launcher's Second Space tab.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = sovereignAccent, contentColor = Color.White)
        ) { Text("Exit to Main Space", fontWeight = FontWeight.Bold) }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = {
                try {
                    val launcherApps = activity.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
                    val main = launcherApps.getActivityList(activity.packageName, Process.myUserHandle())
                        .firstOrNull { it.componentName.className == MainActivity::class.java.name }
                    if (main != null) {
                        launcherApps.startMainActivity(main.componentName, Process.myUserHandle(), null, null)
                    }
                } catch (e: Exception) { }
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
        ) { Text("Open full Sovereign", fontWeight = FontWeight.Bold) }
        Spacer(modifier = Modifier.height(16.dp))
        Text("Apps in this space", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(8.dp))
        if (apps.isEmpty()) {
            Text(
                "No apps yet. Clone some in from Main Space: Sovereign, Spirit tab, Second Space card, Add apps.",
                color = Color(0xFF9CA3AF), fontSize = 12.sp
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(apps) { app ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                try {
                                    val launcherApps = activity.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
                                    launcherApps.startMainActivity(app.component, Process.myUserHandle(), null, null)
                                } catch (e: Exception) {
                                    Toast.makeText(activity, "Couldn't open ${app.label}", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(vertical = 10.dp)
                    ) {
                        Text(app.label, color = Color.White, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

package com.sovereign.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Second Space, the Parallel Space shape (founder, Dec 9, 2026):
 * the space opens as a simple app list INSIDE the main app - the
 * apps that live in the space, tap one to run it there. Not a jump
 * into the in-space Sovereign (which reads as "just a clone of the
 * app"), not a stray entry in the phone's app list (this activity
 * has no launcher filter and is not exported).
 *
 * Everything here is read from the MAIN side: main-to-space queries
 * through LauncherApps are allowed (it is only the reverse direction
 * current builds refuse), and starting one of the space's apps from
 * here is the same startMainActivity call the card's old Open used -
 * the app itself still runs inside the space, where it belongs.
 */
class SecondSpaceListActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (SecondSpace.runningInSpace(this)) {
            // The list is a main-side door; inside the space the
            // space's own home screen is the face. Never show both.
            finish()
            return
        }
        setContent { SpaceListScreen(this) }
    }
}

private data class ListedSpaceApp(
    val label: String,
    val component: ComponentName,
    val icon: Bitmap?
)

/**
 * The space's apps, read from the main side. Sovereign's own
 * components are excluded on purpose: the list is the space's
 * stuff, not another door back into Sovereign itself.
 */
private fun loadSpaceAppsFromMain(context: Context): List<ListedSpaceApp> {
    val handle = SecondSpace.spaceHandle(context) ?: return emptyList()
    return try {
        val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
        val density = context.resources.displayMetrics.densityDpi
        launcherApps.getActivityList(null, handle)
            .filter { it.componentName.packageName != context.packageName }
            .distinctBy { it.componentName.packageName }
            .map { info ->
                ListedSpaceApp(
                    label = info.label?.toString() ?: info.componentName.packageName,
                    component = info.componentName,
                    icon = try {
                        info.getIcon(density)?.toBitmap(96, 96)
                    } catch (e: Exception) {
                        null
                    }
                )
            }
            .sortedBy { it.label.lowercase() }
    } catch (e: Exception) {
        emptyList()
    }
}

@Composable
private fun SpaceListScreen(activity: SecondSpaceListActivity) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<ListedSpaceApp>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { loadSpaceAppsFromMain(activity) }
        loaded = true
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B10))
            .statusBarsPadding()
            .padding(20.dp)
    ) {
        Text("Second Space", color = sovereignAccent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(
            "The apps living in your space. Tap one to open it - it runs inside the space, apart from your main phone.",
            color = Color(0xFF9CA3AF), fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(14.dp))
        Button(
            onClick = { activity.finish() },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A35), contentColor = Color.White)
        ) { Text("Back", fontWeight = FontWeight.Bold) }
        Spacer(modifier = Modifier.height(16.dp))
        if (!loaded) {
            Text("Reading the space...", color = Color(0xFF9CA3AF), fontSize = 12.sp)
        } else if (apps.isEmpty()) {
            Text(
                "Nothing in the space yet. Add apps from Main Space: Sovereign, Spirit tab, Second Space card, Add apps from Main Space.",
                color = Color(0xFF9CA3AF), fontSize = 12.sp
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(apps) { app ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val handle = SecondSpace.spaceHandle(context)
                                if (handle == null) {
                                    Toast.makeText(context, "The space is not there anymore.", Toast.LENGTH_SHORT).show()
                                    return@clickable
                                }
                                try {
                                    val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
                                    launcherApps.startMainActivity(app.component, handle, null, null)
                                } catch (e: Exception) {
                                    Toast.makeText(context, "Couldn't open ${app.label}", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (app.icon != null) {
                            Image(
                                bitmap = app.icon.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.size(40.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                        }
                        Text(app.label, color = Color.White, fontSize = 15.sp)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            "Add or remove apps from the Second Space card in the Spirit tab.",
            color = Color(0xFF9CA3AF), fontSize = 11.sp
        )
    }
}

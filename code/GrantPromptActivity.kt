package com.sovereign.app

import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GrantPromptActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val hintId = intent.getLongExtra("sovereign_grant_id", -1L)
        setContent {
            GrantPromptScreen(hintId = hintId, onFinish = { finish() })
        }
    }
    
    override fun onResume() {
        super.onResume()
        // We will just fetch inside the Composable using LaunchedEffect or side effects
    }
}

@Composable
fun GrantPromptScreen(hintId: Long, onFinish: () -> Unit) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    
    var pendingGrants by remember { mutableStateOf<List<SovereignSu.PendingGrant>?>(null) }
    var actioning by remember { mutableStateOf(false) }
    var showTimeout by remember { mutableStateOf(false) }

    val fetchGrants = {
        coroutineScope.launch(Dispatchers.IO) {
            val grants = SovereignSu.pendingGrants()
            withContext(Dispatchers.Main) {
                pendingGrants = grants
                if (grants.isEmpty()) {
                    showTimeout = true
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        fetchGrants()
    }

    val theme = currentTheme()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.backgroundFill ?: Color(0xFF121218)),
        contentAlignment = Alignment.Center
    ) {
        val grants = pendingGrants
        if (grants == null && !showTimeout) {
            CircularProgressIndicator(color = theme.accent)
        } else if (showTimeout) {
            Card(
                modifier = Modifier
                    .fillMaxWidth(0.9f),
                colors = CardDefaults.cardColors(containerColor = theme.cardFill),
                border = theme.cardBorder?.let { androidx.compose.foundation.BorderStroke(1.dp, it) }
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Text(
                        text = "Request Timed Out",
                        color = theme.headingText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "This request timed out and was denied.",
                        color = theme.bodyText,
                        fontSize = 14.sp
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(
                        onClick = onFinish,
                        modifier = Modifier.align(Alignment.End),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accent,
                            contentColor = theme.buttonText
                        )
                    ) {
                        Text("Close", fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else if (grants != null) {
            // Find matched or oldest
            val match = grants.find { it.id == hintId }
            val oldest = grants.minByOrNull { it.ageSecs } // Assuming higher ageSecs = older, wait... "age_secs" is how old it is. So maxByOrNull?
            // Actually ageSecs is how long ago it was created, so max is oldest. But usually "oldest" means oldest in queue (smallest ID or largest age). Let's use maxByOrNull.
            val target = match ?: grants.maxByOrNull { it.ageSecs }!!
            
            val pm = context.packageManager
            val firstPkg = target.packages.firstOrNull() ?: "unknown"
            val appLabel = try {
                val appInfo = pm.getApplicationInfo(firstPkg, 0)
                pm.getApplicationLabel(appInfo).toString()
            } catch (e: Exception) {
                firstPkg
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth(0.9f),
                colors = CardDefaults.cardColors(containerColor = theme.cardFill),
                border = theme.cardBorder?.let { androidx.compose.foundation.BorderStroke(1.dp, it) }
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Root Request",
                                color = theme.headingText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "$appLabel ($firstPkg) • UID ${target.uid}",
                                color = theme.mutedText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    
                    Spacer(modifier = Modifier.height(16.dp))
                    
                    val argvRender = target.argv.joinToString(" ") { "\"$it\"" }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF000000).copy(alpha = 0.3f))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = argvRender,
                            color = theme.bodyText,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    
                    if (target.cwd.isNotEmpty() && target.cwd != "/") {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "cwd: ${target.cwd}",
                            color = theme.mutedText,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    
                    Spacer(modifier = Modifier.height(24.dp))
                    
                    val onVerdict = { verdictStr: String ->
                        actioning = true
                        coroutineScope.launch(Dispatchers.IO) {
                            val success = SovereignSu.sendVerdict(target.id, verdictStr)
                            withContext(Dispatchers.Main) {
                                if (success) {
                                    onFinish()
                                } else {
                                    showTimeout = true
                                    actioning = false
                                }
                            }
                        }
                    }
                    
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onVerdict("always") },
                            enabled = !actioning,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = theme.accent,
                                contentColor = theme.buttonText
                            ),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Always allow", fontWeight = FontWeight.Bold)
                        }
                        
                        Button(
                            onClick = { onVerdict("once") },
                            enabled = !actioning,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = theme.accent.copy(alpha = 0.2f),
                                contentColor = theme.accent
                            ),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Allow once", fontWeight = FontWeight.Bold)
                        }
                        
                        Button(
                            onClick = { onVerdict("deny") },
                            enabled = !actioning,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFEF4444),
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Deny", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

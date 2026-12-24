package com.sovereign.app

import androidx.compose.ui.res.stringResource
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
import kotlinx.coroutines.delay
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
    var shownId by remember { mutableStateOf<Long?>(null) }
    // Round 5: visible countdown. The daemon holds a parked request for
    // 60 s and reports its age (ageSecs) on every poll; the display ticks
    // locally each second and re-syncs from the daemon on each 2 s poll.
    var remainingSecs by remember { mutableStateOf<Long?>(null) }

    // Re-check while the prompt is open (round 3 fix). The first version
    // fetched once at open, so when the daemon's 60 s timeout resolved the
    // parked request underneath an open prompt, the prompt sat there as a
    // zombie offering buttons for a dead request. Now: poll every 2 s, and
    // if the request being shown is gone from the pending list (or the
    // list is empty), fall through to the timed-out card.
    LaunchedEffect(Unit) {
        while (!showTimeout) {
            val grants = withContext(Dispatchers.IO) { SovereignSu.pendingGrants() }
            pendingGrants = grants
            // Re-sync the countdown from the daemon's own age report,
            // selecting the request the same way the card below does.
            val current = grants.find { it.id == hintId }
                ?: grants.find { it.id == shownId }
                ?: grants.maxByOrNull { it.ageSecs }
            if (current != null) {
                remainingSecs = (60L - current.ageSecs).coerceIn(0L, 60L)
            }
            val shown = shownId
            if (grants.isEmpty() || (shown != null && grants.none { it.id == shown })) {
                showTimeout = true
                break
            }
            if (actioning) break
            delay(2000)
        }
    }

    // Local 1 s ticker so the countdown moves smoothly between polls.
    LaunchedEffect(Unit) {
        while (!showTimeout) {
            delay(1000)
            val r = remainingSecs
            if (r != null && r > 0) remainingSecs = r - 1
        }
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
                        text = stringResource(R.string.request_timed_out),
                        color = theme.headingText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.this_request_timed_out_and_was_denied),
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
                        Text(stringResource(R.string.close), fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else if (grants != null) {
            // Find matched or oldest (ageSecs = seconds since the request
            // parked, so the largest age is the oldest request).
            val match = grants.find { it.id == hintId }
            val target = match ?: grants.maxByOrNull { it.ageSecs }!!
            LaunchedEffect(target.id) { shownId = target.id }
            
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
                                text = stringResource(R.string.root_request),
                                color = theme.headingText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "$appLabel ($firstPkg)",
                                color = theme.mutedText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = tr(R.string.gpa2_uid, target.uid),
                                color = theme.mutedText,
                                fontSize = 12.sp,
                                maxLines = 1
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

                    val remaining = remainingSecs
                    if (remaining != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.fmt_expires_in, remaining / 60, (remaining % 60).toString().padStart(2, '0')),
                            color = if (remaining <= 10) Color(0xFFEF4444) else theme.mutedText,
                            fontSize = 12.sp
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
                            Text(stringResource(R.string.always_allow), fontWeight = FontWeight.Bold)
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
                            Text(stringResource(R.string.allow_once), fontWeight = FontWeight.Bold)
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
                            Text(stringResource(R.string.deny), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

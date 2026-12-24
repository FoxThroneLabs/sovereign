package com.sovereign.app.shizuku

import com.sovereign.app.R
import com.sovereign.app.tr
import androidx.compose.ui.res.stringResource
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuApiConstants

/**
 * Stage 3 — Sovereign's Shizuku permission-confirmation activity.
 *
 * Started by Sovereign's Shizuku server process (running as shell) when a
 * client app calls IShizukuService.requestPermission. Mirrors the contract
 * of Shizuku's RequestPermissionActivity: extras uid/pid/requestCode/
 * applicationInfo in, dispatchPermissionConfirmationResult back to the
 * server with the user's decision. The manifest guards this activity with
 * INTERACT_ACROSS_USERS_FULL so only the shell/system can launch it.
 */
class ShizukuGrantActivity : ComponentActivity() {

    private var replied = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uid = intent.getIntExtra("uid", -1)
        val pid = intent.getIntExtra("pid", -1)
        val requestCode = intent.getIntExtra("requestCode", 0)
        @Suppress("DEPRECATION")
        val ai: ApplicationInfo? =
            if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra("applicationInfo", ApplicationInfo::class.java)
            } else {
                intent.getParcelableExtra("applicationInfo") as? ApplicationInfo
            }

        if (uid < 0 || ai == null) {
            finish()
            return
        }

        val pm = packageManager
        val label = pm.getApplicationLabel(ai).toString()
        val iconBitmap = try {
            pm.getApplicationIcon(ai).toBitmap(96, 96).asImageBitmap()
        } catch (e: Exception) {
            null
        }

        setContent {
            // Sovereign's own dark palette - the stock Material light
            // theme this dialog shipped with in P1 clashed with the app.
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFE0B84F),
                    onPrimary = Color(0xFF1A1405),
                    background = Color(0xFF0B0E14),
                    surface = Color(0xFF161B26),
                    onSurface = Color(0xFFE8E4D8),
                    onBackground = Color(0xFFE8E4D8)
                )
            ) {
              Surface(color = Color(0xFF0B0E14)) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (iconBitmap != null) {
                            Image(
                                bitmap = iconBitmap,
                                contentDescription = label,
                                modifier = Modifier.size(56.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.this_app_wants_to_use_sovereign_s_shizuku_access) +
                                tr(R.string.sz_that_lets_it_run_commands_with),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(Modifier.height(20.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            OutlinedButton(onClick = { reply(uid, pid, requestCode, allowed = false, onetime = false) }) {
                                Text(stringResource(R.string.deny))
                            }
                            OutlinedButton(onClick = { reply(uid, pid, requestCode, allowed = true, onetime = true) }) {
                                Text(stringResource(R.string.allow_once))
                            }
                            Button(onClick = { reply(uid, pid, requestCode, allowed = true, onetime = false) }) {
                                Text(stringResource(R.string.allow))
                            }
                        }
                    }
                }
              }
            }
        }
    }

    private fun reply(uid: Int, pid: Int, requestCode: Int, allowed: Boolean, onetime: Boolean) {
        if (replied) return
        replied = true
        try {
            val data = Bundle()
            data.putBoolean(ShizukuApiConstants.REQUEST_PERMISSION_REPLY_ALLOWED, allowed)
            data.putBoolean(ShizukuApiConstants.REQUEST_PERMISSION_REPLY_IS_ONETIME, onetime)
            Shizuku.dispatchPermissionConfirmationResult(uid, pid, requestCode, data)
        } catch (e: Exception) {
            // Server unreachable — nothing to reply to.
        }
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        // If the user backed out without choosing, treat it as a one-time deny
        // so the requesting app is not left hanging.
        if (!replied && !isChangingConfigurations) {
            val uid = intent.getIntExtra("uid", -1)
            val pid = intent.getIntExtra("pid", -1)
            val requestCode = intent.getIntExtra("requestCode", 0)
            if (uid >= 0) {
                try {
                    val data = Bundle()
                    data.putBoolean(ShizukuApiConstants.REQUEST_PERMISSION_REPLY_ALLOWED, false)
                    data.putBoolean(ShizukuApiConstants.REQUEST_PERMISSION_REPLY_IS_ONETIME, true)
                    Shizuku.dispatchPermissionConfirmationResult(uid, pid, requestCode, data)
                } catch (e: Exception) {
                    // ignored — server already gone
                }
            }
        }
    }
}

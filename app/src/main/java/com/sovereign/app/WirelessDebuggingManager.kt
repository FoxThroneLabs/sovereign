package com.sovereign.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.sovereign.app.shizuku.Stage3Shizuku
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class WirelessStatus {
    object Idle : WirelessStatus()
    object Searching : WirelessStatus()
    data class FoundPairing(val host: String, val port: Int) : WirelessStatus()
    object Pairing : WirelessStatus()
    object Paired : WirelessStatus()
    data class FoundConnect(val host: String, val port: Int) : WirelessStatus()
    object Starting : WirelessStatus()
    object Connected : WirelessStatus()
    /** The phone answered but refused Foxlink's key: the debugging
     *  authorization was revoked. Only re-pairing fixes this, so no
     *  automatic retry is ever started from this state. */
    object PairingLost : WirelessStatus()
    /** The lane or the phone is unreachable right now (Wi-Fi drop,
     *  phone rebooting, wireless debugging off). Transient: opening
     *  Sovereign or tapping Retry tries again. */
    object Interrupted : WirelessStatus()
    data class Failed(val reason: String) : WirelessStatus()
}

object WirelessDebuggingManager {

    // v2 channel: the original channel was created with vibration locked
    // OFF, and Android never lets an app change a channel's settings after
    // creation - and without sound or vibration a HIGH-importance
    // notification sits in the shade instead of dropping down as a banner
    // the way Shizuku's does. A fresh channel id escapes the old settings.
    private const val CHANNEL_ID = "sovereign_wireless_pairing_v2"
    private const val NOTIF_ID = 1001

    const val SERVICE_PAIRING = "_adb-tls-pairing._tcp"
    const val SERVICE_CONNECT = "_adb-tls-connect._tcp"

    private val _status = MutableStateFlow<WirelessStatus>(WirelessStatus.Idle)
    val status: StateFlow<WirelessStatus> = _status

    private var multicastLock: WifiManager.MulticastLock? = null

    @Volatile
    private var appContext: Context? = null

    var lastDiscoveredPairingHost: String? = null
    var lastDiscoveredPairingPort: Int? = null

    var lastDiscoveredConnectHost: String? = null
    var lastDiscoveredConnectPort: Int? = null

    fun setStatus(newStatus: WirelessStatus) {
        _status.value = newStatus
    }

    fun acquireMulticastLock(context: Context) {
        if (multicastLock == null) {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            multicastLock = wifiManager.createMulticastLock("sovereign_mdns").apply {
                setReferenceCounted(false)
                acquire()
            }
        } else if (multicastLock?.isHeld == false) {
            multicastLock?.acquire()
        }
    }

    fun releaseMulticastLock() {
        if (multicastLock?.isHeld == true) {
            multicastLock?.release()
        }
    }

    // Discovery itself lives in FoxlinkDiscoveryService (foreground
    // service, Shizuku-style) so the search is not throttled while the
    // user is in Settings. These entry points keep their signatures;
    // they only route to the service now.

    // Android 17 gates local-network access behind ACCESS_LOCAL_NETWORK.
    // Without it, NSD discovery silently hears nothing forever (proven
    // 2026-11-25: denied prompt in the morning, discovery deaf until a
    // manual pm grant). Every discovery entry point checks first and
    // fails honestly, naming the permission, instead of a fake
    // "Searching..." that can never succeed.
    const val LOCAL_NETWORK_DENIED_REASON =
        "Local network permission is off - Android hides wireless debugging from Foxlink without it. Allow Local network in Settings > Apps > Sovereign > Permissions, then try again."

    fun localNetworkGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < 36 ||
            context.checkSelfPermission(android.Manifest.permission.ACCESS_LOCAL_NETWORK) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun startPairingDiscovery(context: Context, scope: CoroutineScope) {
        appContext = context.applicationContext
        if (!localNetworkGranted(context)) {
            _status.value = WirelessStatus.Failed(LOCAL_NETWORK_DENIED_REASON)
            return
        }
        _status.value = WirelessStatus.Searching
        FoxlinkDiscoveryService.startPairing(context.applicationContext)
    }

    fun stopPairingDiscovery() {
        appContext?.let { FoxlinkDiscoveryService.stopPairing(it) }
    }

    fun startConnectDiscovery(context: Context, scope: CoroutineScope, onConnected: () -> Unit) {
        appContext = context.applicationContext
        // PairingLost is terminal until the user acts: an automatic
        // retry would be refused again and would stomp the honest
        // status with a fake "Searching". The Spirit card's Retry
        // button clears PairingLost to Idle first when tapped.
        if (_status.value is WirelessStatus.PairingLost) return
        if (!localNetworkGranted(context)) {
            _status.value = WirelessStatus.Failed(LOCAL_NETWORK_DENIED_REASON)
            return
        }
        if (_status.value !is WirelessStatus.Starting) {
            _status.value = WirelessStatus.Searching
        }
        FoxlinkDiscoveryService.startConnect(context.applicationContext)
    }

    fun stopConnectDiscovery() {
        appContext?.let { FoxlinkDiscoveryService.stopConnect(it) }
    }

    fun connectAndVerifyLane(
        context: Context,
        host: String,
        port: Int,
        scope: CoroutineScope,
        onConnected: () -> Unit
    ) {
        _status.value = WirelessStatus.Starting
        scope.launch(Dispatchers.IO) {
            try {
                // FoxlinkLane verifies with the same echo, then KEEPS the
                // session open so features can run through it — Connected
                // now means a live lane, not a passed one-shot test.
                val laneOk = FoxlinkLane.connect(context, host, port)
                withContext(Dispatchers.Main) {
                    if (laneOk) {
                        _status.value = WirelessStatus.Connected
                        onConnected()
                        // Stage 3: a live lane is the server's cue to
                        // auto-start (no-op when it is already running).
                        Stage3Shizuku.onLaneReady(context)
                    } else {
                        _status.value = when (FoxlinkLane.lastFailureKind) {
                            FoxlinkLane.LaneFailureKind.AUTH_REFUSED ->
                                WirelessStatus.PairingLost
                            FoxlinkLane.LaneFailureKind.UNREACHABLE,
                            FoxlinkLane.LaneFailureKind.TIMEOUT ->
                                WirelessStatus.Interrupted
                            else -> WirelessStatus.Failed(
                                FoxlinkLane.lastError ?: tr(R.string.wdm2_lane_test_failed)
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _status.value = WirelessStatus.Failed(tr(R.string.fl_connection_failed, e.message ?: e.javaClass.simpleName))
                }
            } finally {
                releaseMulticastLock()
            }
        }
    }

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Wireless Debugging Pairing",
                NotificationManager.IMPORTANCE_HIGH
            )
            // Sound + vibration are what make a HIGH-importance
            // notification actually drop down as a heads-up banner.
            channel.setSound(
                android.provider.Settings.System.DEFAULT_NOTIFICATION_URI,
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            channel.enableVibration(true)
            channel.vibrationPattern = longArrayOf(0, 180, 120, 180)
            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    fun postPairingNotification(context: Context, host: String, port: Int) {
        val notificationManager = NotificationManagerCompat.from(context)
        try {
            notificationManager.notify(
                NOTIF_ID,
                buildPairingNotification(context, host, port, ongoing = false)
            )
        } catch (e: SecurityException) {
            // Notification permission not granted
        }
    }

    /**
     * The pairing prompt as a notification object, so the Foxlink
     * foreground service can also mirror it onto its own
     * always-visible shade entry (FoxlinkDiscoveryService).
     */
    fun buildPairingNotification(
        context: Context,
        host: String,
        port: Int,
        ongoing: Boolean
    ): Notification {
        createNotificationChannel(context)

        val remoteInput = RemoteInput.Builder("key_pairing_code")
            .setLabel("Enter 6-digit pairing code")
            .build()

        val intent = Intent(context, SovereignPairingReceiver::class.java).apply {
            action = "com.sovereign.app.ACTION_PAIR_CODE"
            putExtra("extra_host", host)
            putExtra("extra_port", port)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )

        // Founder fix 2026-12-09: tapping the notification itself must
        // open a real code-entry screen. Before this the notification had
        // no content intent, so its "Tap to enter 6-digit code" text was
        // a dead promise - the only entry was the RemoteInput action
        // hidden in the expanded notification.
        val tapIntent = Intent(context, PairingActivity::class.java).apply {
            putExtra("extra_host", host)
            putExtra("extra_port", port)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val tapPendingIntent = PendingIntent.getActivity(
            context,
            NOTIF_ID,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val action = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Enter pairing code",
            pendingIntent
        ).addRemoteInput(remoteInput).build()

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(tr(R.string.wdm_wireless_debugging_discovered))
            .setContentText(tr(R.string.wdm_pairing_service_found_on_port_tap, port))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(!ongoing)
            .setOngoing(ongoing)
            .setContentIntent(tapPendingIntent)
            // Own group: keeps this alert a separate shade entry instead of being
            // folded into the Foxlink listening (FGS) entry (founder report 2026-12-09).
            .setGroup("sovereign_pairing_alert")
            .addAction(action)

        return builder.build()
    }

    fun cancelNotification(context: Context) {
        val notificationManager = NotificationManagerCompat.from(context)
        notificationManager.cancel(NOTIF_ID)
    }
}

package com.sovereign.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.flyfishxu.kadb.Kadb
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
    data class Failed(val reason: String) : WirelessStatus()
}

object WirelessDebuggingManager {

    private const val CHANNEL_ID = "sovereign_wireless_pairing"
    private const val NOTIF_ID = 1001

    const val SERVICE_PAIRING = "_adb-tls-pairing._tcp"
    const val SERVICE_CONNECT = "_adb-tls-connect._tcp"

    private val _status = MutableStateFlow<WirelessStatus>(WirelessStatus.Idle)
    val status: StateFlow<WirelessStatus> = _status

    private var multicastLock: WifiManager.MulticastLock? = null
    private var nsdManager: NsdManager? = null

    private var pairingDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var connectDiscoveryListener: NsdManager.DiscoveryListener? = null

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

    fun startPairingDiscovery(context: Context, scope: CoroutineScope) {
        acquireMulticastLock(context)
        _status.value = WirelessStatus.Searching

        nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager

        stopPairingDiscovery()

        pairingDiscoveryListener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _status.value = WirelessStatus.Failed("Pairing mDNS discovery start failed: $errorCode")
                releaseMulticastLock()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                releaseMulticastLock()
            }

            override fun onDiscoveryStarted(serviceType: String) {}

            override fun onDiscoveryStopped(serviceType: String) {
                releaseMulticastLock()
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                nsdManager?.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        // Retry resolve or ignore
                    }

                    override fun onServiceResolved(resolvedInfo: NsdServiceInfo) {
                        val host = resolvedInfo.host?.hostAddress ?: "127.0.0.1"
                        val port = resolvedInfo.port
                        lastDiscoveredPairingHost = host
                        lastDiscoveredPairingPort = port
                        _status.value = WirelessStatus.FoundPairing(host, port)
                        postPairingNotification(context, host, port)
                    }
                })
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
        }

        try {
            nsdManager?.discoverServices(
                "$SERVICE_PAIRING.",
                NsdManager.PROTOCOL_DNS_SD,
                pairingDiscoveryListener
            )
        } catch (e: Exception) {
            _status.value = WirelessStatus.Failed("mDNS error: ${e.message}")
        }
    }

    fun stopPairingDiscovery() {
        pairingDiscoveryListener?.let {
            try {
                nsdManager?.stopServiceDiscovery(it)
            } catch (ignored: Exception) {}
        }
        pairingDiscoveryListener = null
    }

    fun startConnectDiscovery(context: Context, scope: CoroutineScope, onConnected: () -> Unit) {
        acquireMulticastLock(context)
        if (_status.value !is WirelessStatus.Starting) {
            _status.value = WirelessStatus.Searching
        }

        if (nsdManager == null) {
            nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
        }

        stopConnectDiscovery()

        connectDiscoveryListener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _status.value = WirelessStatus.Failed("Connect mDNS discovery start failed: $errorCode")
                releaseMulticastLock()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                releaseMulticastLock()
            }

            override fun onDiscoveryStarted(serviceType: String) {}

            override fun onDiscoveryStopped(serviceType: String) {
                releaseMulticastLock()
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                nsdManager?.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        // Ignore
                    }

                    override fun onServiceResolved(resolvedInfo: NsdServiceInfo) {
                        val host = resolvedInfo.host?.hostAddress ?: "127.0.0.1"
                        val port = resolvedInfo.port
                        lastDiscoveredConnectHost = host
                        lastDiscoveredConnectPort = port
                        _status.value = WirelessStatus.FoundConnect(host, port)
                        stopConnectDiscovery()

                        // Trigger auto-connect and lane verification
                        connectAndVerifyLane(context, host, port, scope, onConnected)
                    }
                })
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
        }

        try {
            nsdManager?.discoverServices(
                "$SERVICE_CONNECT.",
                NsdManager.PROTOCOL_DNS_SD,
                connectDiscoveryListener
            )
        } catch (e: Exception) {
            _status.value = WirelessStatus.Failed("Connect mDNS error: ${e.message}")
        }
    }

    fun stopConnectDiscovery() {
        connectDiscoveryListener?.let {
            try {
                nsdManager?.stopServiceDiscovery(it)
            } catch (ignored: Exception) {}
        }
        connectDiscoveryListener = null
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
                WirelessAdb.ensureIdentity(context)
                Kadb.create(host, port).use { kadb ->
                    val response = kadb.shell("echo SOVEREIGN_LANE_OK")
                    val laneOk = response.exitCode == 0 &&
                            response.output.contains("SOVEREIGN_LANE_OK")
                    withContext(Dispatchers.Main) {
                        if (laneOk) {
                            _status.value = WirelessStatus.Connected
                            onConnected()
                        } else {
                            val detail = response.output.trim()
                            _status.value = WirelessStatus.Failed(
                                "Lane test failed (exit ${response.exitCode})" +
                                        if (detail.isNotBlank()) ": $detail" else ""
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _status.value = WirelessStatus.Failed("Connection failed: ${e.message ?: e.javaClass.simpleName}")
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
            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    fun postPairingNotification(context: Context, host: String, port: Int) {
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

        val action = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Enter pairing code",
            pendingIntent
        ).addRemoteInput(remoteInput).build()

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Wireless Debugging Discovered")
            .setContentText("Pairing service found on port $port. Tap to enter 6-digit code.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .addAction(action)

        val notificationManager = NotificationManagerCompat.from(context)
        try {
            notificationManager.notify(NOTIF_ID, builder.build())
        } catch (e: SecurityException) {
            // Notification permission not granted
        }
    }

    fun cancelNotification(context: Context) {
        val notificationManager = NotificationManagerCompat.from(context)
        notificationManager.cancel(NOTIF_ID)
    }
}

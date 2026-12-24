package com.sovereign.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Foxlink discovery, Shizuku-style: the search runs in a foreground
 * service so Android does not throttle or kill it while the user is
 * over in Settings with the pairing screen open, and found services
 * are resolved with the modern ServiceInfoCallback (API 34+) instead
 * of the deprecated one-shot resolveService, with retries. The legacy
 * resolveService path remains for older Android versions. A watchdog
 * restarts a search that has sat silent for 45 seconds, so a dead
 * listener never spins forever.
 *
 * Results are written into WirelessDebuggingManager's status flow;
 * this service owns only the searching.
 */
class FoxlinkDiscoveryService : Service() {

    companion object {
        const val ACTION_START_PAIRING = "com.sovereign.app.foxlink.START_PAIRING"
        const val ACTION_START_CONNECT = "com.sovereign.app.foxlink.START_CONNECT"
        const val ACTION_STOP_PAIRING = "com.sovereign.app.foxlink.STOP_PAIRING"
        const val ACTION_STOP_CONNECT = "com.sovereign.app.foxlink.STOP_CONNECT"

        private const val SEARCH_CHANNEL_ID = "sovereign_foxlink_search"
        private const val SEARCH_NOTIF_ID = 1002
        private const val MAX_RESOLVE_ATTEMPTS = 3
        private const val WATCHDOG_INTERVAL_MS = 45_000L
        private const val CONNECT_SEARCH_CAP_MS = 120_000L

        @Volatile
        private var instance: FoxlinkDiscoveryService? = null

        fun startPairing(context: Context) = start(context, ACTION_START_PAIRING)

        fun startConnect(context: Context) = start(context, ACTION_START_CONNECT)

        fun stopPairing(context: Context) = stop(context, ACTION_STOP_PAIRING)

        fun stopConnect(context: Context) = stop(context, ACTION_STOP_CONNECT)

        private fun start(context: Context, action: String) {
            val intent = Intent(context, FoxlinkDiscoveryService::class.java).setAction(action)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                // If the system refuses a foreground-service start, fall back
                // to a plain start so discovery still runs this session.
                try {
                    context.startService(intent)
                } catch (ignored: Exception) {
                }
            }
        }

        private fun stop(context: Context, action: String) {
            // Only deliver a stop to a service that is actually running;
            // starting one just to stop it would flash its notification.
            if (instance == null) return
            try {
                context.startService(
                    Intent(context, FoxlinkDiscoveryService::class.java).setAction(action)
                )
            } catch (ignored: Exception) {
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // The lane connect launched from onServiceResolved must OUTLIVE this
    // service: resolving the connect service stops the search, which
    // stops the service, and onDestroy cancels serviceScope - killing
    // the Kadb handshake mid-connect and stranding the status on
    // "Connecting Foxlink..." forever (proven 2026-11-25). The lane is
    // a process-level singleton, so its connect runs on its own scope.
    private val laneScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var nsdManager: NsdManager? = null
    private var pairingListener: NsdManager.DiscoveryListener? = null
    private var connectListener: NsdManager.DiscoveryListener? = null
    private var pairingActive = false
    private var connectActive = false
    private var watchdogJob: Job? = null
    private var connectSearchStartedAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        nsdManager = getSystemService(Context.NSD_SERVICE) as NsdManager
        createSearchChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(SEARCH_NOTIF_ID, buildSearchNotification())
        when (intent?.action) {
            ACTION_START_PAIRING -> startPairingSearch()
            ACTION_START_CONNECT -> startConnectSearch()
            ACTION_STOP_PAIRING -> stopPairingSearch()
            ACTION_STOP_CONNECT -> stopConnectSearch()
        }
        updateForegroundState()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopPairingSearchInternal()
        stopConnectSearchInternal()
        pairingActive = false
        connectActive = false
        WirelessDebuggingManager.releaseMulticastLock()
        serviceScope.cancel()
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    private fun updateForegroundState() {
        if (!pairingActive && !connectActive) {
            WirelessDebuggingManager.releaseMulticastLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun ensureWatchdog() {
        if (watchdogJob?.isActive == true) return
        watchdogJob = serviceScope.launch {
            while (true) {
                delay(WATCHDOG_INTERVAL_MS)
                val status = WirelessDebuggingManager.status.value
                if (status is WirelessStatus.PairingLost) {
                    // Terminal until the user re-pairs: never spin a
                    // search over the top of the honest status.
                    if (connectActive) stopConnectSearch()
                } else if (status is WirelessStatus.Searching) {
                    if (pairingActive) {
                        startPairingSearch()
                    } else if (connectActive) {
                        // F16: a connect search that finds nothing must
                        // not strand the UI on "Searching..." forever.
                        // Past the cap it lands on Interrupted - the
                        // phone is simply not reachable right now.
                        val elapsed = System.currentTimeMillis() - connectSearchStartedAt
                        if (connectSearchStartedAt > 0 && elapsed > CONNECT_SEARCH_CAP_MS) {
                            stopConnectSearch()
                            WirelessDebuggingManager.setStatus(WirelessStatus.Interrupted)
                        } else {
                            startConnectSearch()
                        }
                    }
                }
                if (!pairingActive && !connectActive) break
            }
        }
    }

    // ----- Pairing discovery -----

    private fun startPairingSearch() {
        WirelessDebuggingManager.acquireMulticastLock(applicationContext)
        WirelessDebuggingManager.setStatus(WirelessStatus.Searching)
        stopPairingSearchInternal()
        pairingActive = true

        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                pairingActive = false
                WirelessDebuggingManager.setStatus(
                    WirelessStatus.Failed(tr(R.string.fds2_pairing_mdns_discovery_start_failed, errorCode))
                )
                updateForegroundState()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

            override fun onDiscoveryStarted(serviceType: String) {}

            override fun onDiscoveryStopped(serviceType: String) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveService(serviceInfo, isPairing = true, attempt = 1)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
        }
        pairingListener = listener
        try {
            nsdManager?.discoverServices(
                "${WirelessDebuggingManager.SERVICE_PAIRING}.",
                NsdManager.PROTOCOL_DNS_SD,
                listener
            )
        } catch (e: Exception) {
            pairingActive = false
            WirelessDebuggingManager.setStatus(
                WirelessStatus.Failed(tr(R.string.fds2_mdns_error, e.message))
            )
            updateForegroundState()
        }
        ensureWatchdog()
    }

    private fun stopPairingSearch() {
        stopPairingSearchInternal()
        pairingActive = false
        // Restore the plain listening text on the foreground entry if
        // the service lives on for the connect search.
        if (connectActive) {
            try {
                getSystemService(NotificationManager::class.java)
                    ?.notify(SEARCH_NOTIF_ID, buildSearchNotification())
            } catch (ignored: Exception) {
            }
        }
        updateForegroundState()
    }

    private fun stopPairingSearchInternal() {
        pairingListener?.let {
            try {
                nsdManager?.stopServiceDiscovery(it)
            } catch (ignored: Exception) {
            }
        }
        pairingListener = null
    }

    // ----- Connect discovery -----

    private fun startConnectSearch() {
        WirelessDebuggingManager.acquireMulticastLock(applicationContext)
        if (WirelessDebuggingManager.status.value !is WirelessStatus.Starting) {
            if (WirelessDebuggingManager.status.value !is WirelessStatus.Searching) {
                connectSearchStartedAt = System.currentTimeMillis()
            }
            WirelessDebuggingManager.setStatus(WirelessStatus.Searching)
        }
        stopConnectSearchInternal()
        connectActive = true

        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                connectActive = false
                WirelessDebuggingManager.setStatus(
                    WirelessStatus.Failed(tr(R.string.fds2_connect_mdns_discovery_start_failed, errorCode))
                )
                updateForegroundState()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

            override fun onDiscoveryStarted(serviceType: String) {}

            override fun onDiscoveryStopped(serviceType: String) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveService(serviceInfo, isPairing = false, attempt = 1)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
        }
        connectListener = listener
        try {
            nsdManager?.discoverServices(
                "${WirelessDebuggingManager.SERVICE_CONNECT}.",
                NsdManager.PROTOCOL_DNS_SD,
                listener
            )
        } catch (e: Exception) {
            connectActive = false
            WirelessDebuggingManager.setStatus(
                WirelessStatus.Failed(tr(R.string.fds2_connect_mdns_error, e.message))
            )
            updateForegroundState()
        }
        ensureWatchdog()
    }

    private fun stopConnectSearch() {
        stopConnectSearchInternal()
        connectActive = false
        updateForegroundState()
    }

    private fun stopConnectSearchInternal() {
        connectListener?.let {
            try {
                nsdManager?.stopServiceDiscovery(it)
            } catch (ignored: Exception) {
            }
        }
        connectListener = null
    }

    // ----- Resolution -----

    private fun resolveService(serviceInfo: NsdServiceInfo, isPairing: Boolean, attempt: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            resolveModern(serviceInfo, isPairing, attempt)
        } else {
            resolveLegacy(serviceInfo, isPairing, attempt)
        }
    }

    private fun retryResolve(serviceInfo: NsdServiceInfo, isPairing: Boolean, attempt: Int) {
        if (attempt >= MAX_RESOLVE_ATTEMPTS) return
        serviceScope.launch {
            delay(900)
            val stillActive = if (isPairing) pairingActive else connectActive
            if (stillActive) {
                resolveService(serviceInfo, isPairing, attempt + 1)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun resolveModern(serviceInfo: NsdServiceInfo, isPairing: Boolean, attempt: Int) {
        val delivered = AtomicBoolean(false)
        lateinit var callback: NsdManager.ServiceInfoCallback
        callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                retryResolve(serviceInfo, isPairing, attempt)
            }

            override fun onServiceUpdated(updated: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                val legacyHost = updated.host?.hostAddress
                // Foxlink pairs/connects to THIS phone. adbd's pairing
                // server does not accept on the LAN address the NSD
                // callback lists first (ECONNREFUSED, proven 2026-11-25) -
                // it listens on loopback. Prefer a loopback address
                // whenever the service advertises one; fall back to the
                // first advertised address for the off-device case.
                val host = updated.hostAddresses.firstOrNull { it.isLoopbackAddress }?.hostAddress
                    ?: updated.hostAddresses.firstOrNull()?.hostAddress
                    ?: legacyHost
                if (host != null && delivered.compareAndSet(false, true)) {
                    try {
                        nsdManager?.unregisterServiceInfoCallback(callback)
                    } catch (ignored: Exception) {
                    }
                    onServiceResolved(host, updated.port, isPairing)
                }
            }

            override fun onServiceLost() {}

            override fun onServiceInfoCallbackUnregistered() {}
        }
        try {
            nsdManager?.registerServiceInfoCallback(
                serviceInfo,
                ContextCompat.getMainExecutor(this),
                callback
            )
        } catch (e: Exception) {
            retryResolve(serviceInfo, isPairing, attempt)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveLegacy(serviceInfo: NsdServiceInfo, isPairing: Boolean, attempt: Int) {
        try {
            nsdManager?.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(failedInfo: NsdServiceInfo, errorCode: Int) {
                    retryResolve(serviceInfo, isPairing, attempt)
                }

                override fun onServiceResolved(resolvedInfo: NsdServiceInfo) {
                    val host = resolvedInfo.host?.hostAddress ?: "127.0.0.1"
                    onServiceResolved(host, resolvedInfo.port, isPairing)
                }
            })
        } catch (e: Exception) {
            retryResolve(serviceInfo, isPairing, attempt)
        }
    }

    private fun onServiceResolved(host: String, port: Int, isPairing: Boolean) {
        if (isPairing) {
            WirelessDebuggingManager.lastDiscoveredPairingHost = host
            WirelessDebuggingManager.lastDiscoveredPairingPort = port
            WirelessDebuggingManager.setStatus(WirelessStatus.FoundPairing(host, port))
            WirelessDebuggingManager.postPairingNotification(applicationContext, host, port)
            // The standalone alert can be swallowed by the shade before
            // the user ever sees it (founder report 2026-12-09: posted,
            // high importance, yet no entry to tap). The foreground
            // entry always renders, so mirror the same prompt onto it.
            try {
                getSystemService(NotificationManager::class.java)?.notify(
                    SEARCH_NOTIF_ID,
                    WirelessDebuggingManager.buildPairingNotification(
                        applicationContext, host, port, ongoing = true
                    )
                )
            } catch (ignored: Exception) {
            }
        } else {
            WirelessDebuggingManager.lastDiscoveredConnectHost = host
            WirelessDebuggingManager.lastDiscoveredConnectPort = port
            WirelessDebuggingManager.setStatus(WirelessStatus.FoundConnect(host, port))
            stopConnectSearch()
            WirelessDebuggingManager.connectAndVerifyLane(
                applicationContext, host, port, laneScope
            ) {}
        }
    }

    // ----- Foreground notification -----

    private fun createSearchChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                SEARCH_CHANNEL_ID,
                tr(R.string.fx_foxlink_search),
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildSearchNotification(): Notification {
        return NotificationCompat.Builder(this, SEARCH_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(tr(R.string.lbl_foxlink))
            .setContentText(tr(R.string.fds_listening_for_wireless_debugging_on_this))
            .setOngoing(true)
            .setGroup("sovereign_foxlink_status")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}

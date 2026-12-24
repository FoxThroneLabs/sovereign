package com.sovereign.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.RemoteInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SovereignPairingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "com.sovereign.app.ACTION_PAIR_CODE") {
            val results: Bundle? = RemoteInput.getResultsFromIntent(intent)
            val code = results?.getCharSequence("key_pairing_code")?.toString()?.trim()
            val host = intent.getStringExtra("extra_host") ?: "127.0.0.1"
            val port = intent.getIntExtra("extra_port", 0)

            if (!code.isNullOrEmpty() && port > 0) {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        WirelessDebuggingManager.setStatus(WirelessStatus.Pairing)
                        val res = WirelessAdb.pairWithCode(context, host, port, code)

                        withContext(Dispatchers.Main) {
                            if (res.isSuccess) {
                                WirelessDebuggingManager.setStatus(WirelessStatus.Paired)
                                val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
                                prefs.edit().putBoolean("shizuku_wireless_paired", true).apply()
                                WirelessDebuggingManager.cancelNotification(context)
                                WirelessDebuggingManager.stopPairingDiscovery()

                                // Auto-start connect discovery and auto-connect
                                WirelessDebuggingManager.startConnectDiscovery(context, CoroutineScope(Dispatchers.IO)) {
                                    // Connected
                                }
                            } else {
                                val err = res.exceptionOrNull()?.message ?: tr(R.string.sv_pairing_failed)
                                WirelessDebuggingManager.setStatus(WirelessStatus.Failed(err))
                            }
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            WirelessDebuggingManager.setStatus(WirelessStatus.Failed(tr(R.string.spr2_pairing_error, e.message)))
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }
}

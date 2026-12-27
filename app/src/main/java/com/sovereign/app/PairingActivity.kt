package com.sovereign.app

import androidx.compose.foundation.layout.FlowRow

import androidx.compose.ui.res.stringResource
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The pairing-code screen the pairing notification opens when tapped
 * (founder fix, 2026-12-09). Before this, the notification said "Tap to
 * enter 6-digit code" but had no content intent, so tapping it did
 * nothing; the only code entry was a RemoteInput action hidden in the
 * expanded notification or the Manual Entry Fallback buried on the
 * Foxlink card. This screen carries the discovered host/port in its
 * extras, so the code is the only thing left to type.
 */
class PairingActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val host = intent.getStringExtra("extra_host") ?: "127.0.0.1"
        val port = intent.getIntExtra("extra_port", 0)
        val accent = Color(0xFFF97316)

        setContent {
            var code by remember { mutableStateOf("") }
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            var done by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            val appContext = applicationContext

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xB3000000)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .background(Color(0xFF1E1E24), shape = RoundedCornerShape(16.dp))
                        .padding(20.dp)
                ) {
                    Text(
                        text = stringResource(R.string.enter_pairing_code),
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (port > 0) {
                            tr(R.string.pa_wireless_debugging_found_on_port_type, port)
                        } else {
                            tr(R.string.pa_no_pairing_service_was_found_open)
                        },
                        color = Color.Gray,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedTextField(
                        value = code,
                        onValueChange = { if (it.length <= 6) code = it.filter { ch -> ch.isDigit() } },
                        label = { Text(stringResource(R.string.pairing_code)) },
                        singleLine = true,
                        enabled = !busy && !done && port > 0,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 20.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedBorderColor = accent, unfocusedBorderColor = Color.Gray,
                            focusedLabelColor = accent, unfocusedLabelColor = Color.Gray
                        )
                    )
                    if (error != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(text = error!!, color = Color(0xFFF87171), fontSize = 13.sp)
                    }
                    if (done) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(text = stringResource(R.string.paired), color = Color(0xFF4ADE80), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { finish() }, enabled = !busy) {
                            Text(stringResource(R.string.cancel), color = Color.Gray)
                        }
                        Button(
                            onClick = {
                                val codeStr = code.trim()
                                if (codeStr.isEmpty() || port <= 0) {
                                    error = tr(R.string.pa_enter_the_6_digit_code_first)
                                    return@Button
                                }
                                busy = true
                                error = null
                                WirelessDebuggingManager.setStatus(WirelessStatus.Pairing)
                                scope.launch(Dispatchers.IO) {
                                    val res = WirelessAdb.pairWithCode(appContext, host, port, codeStr)
                                    withContext(Dispatchers.Main) {
                                        if (res.isSuccess) {
                                            val prefs = appContext.getSharedPreferences(
                                                "sovereign_prefs", MODE_PRIVATE
                                            )
                                            prefs.edit().putBoolean("shizuku_wireless_paired", true).apply()
                                            WirelessDebuggingManager.setStatus(WirelessStatus.Paired)
                                            WirelessDebuggingManager.cancelNotification(appContext)
                                            WirelessDebuggingManager.stopPairingDiscovery()
                                            WirelessDebuggingManager.startConnectDiscovery(
                                                appContext, CoroutineScope(Dispatchers.IO)
                                            ) { }
                                            done = true
                                            busy = false
                                            scope.launch {
                                                delay(900)
                                                finish()
                                            }
                                        } else {
                                            val err = res.exceptionOrNull()?.message ?: tr(R.string.sv_pairing_failed)
                                            WirelessDebuggingManager.setStatus(WirelessStatus.Failed(err))
                                            error = err
                                            busy = false
                                        }
                                    }
                                }
                            },
                            enabled = !busy && !done && port > 0,
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(if (busy) tr(R.string.auto_pairing) else tr(R.string.pair), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

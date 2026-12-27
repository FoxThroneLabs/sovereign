package com.sovereign.app

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement

import androidx.compose.ui.res.stringResource
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.util.Locale

// Home extras (Dec 8, 2026 round): What's New card + Device Report card.
//
// What's New: a bundled, in-code changelog is the source of truth. The
// beta flavor appends "-beta" to versionName, so lookups and the
// dismissal record both key on the base version ("1.0.3", not
// "1.0.3-beta") — dismissing on beta also dismisses on public.
val SOVEREIGN_CHANGELOG: Map<String, List<String>> = mapOf(
    "1.0.19" to listOf(
        "The Root App Store can finish an install without Sovereign's root. Downloads were never the problem -- every file is hashed and checked before anything else happens, and that hasn't changed. Installing was: the last step ran through Sovereign's own root service, which isn't live yet on most phones, so installs stopped at the door with a confusing error. Now, when Sovereign's root isn't there, the verified file goes to Android's own system installer instead -- you get the normal Android confirm prompt, for the exact file Sovereign already verified. On a phone where Sovereign root is live, installs stay silent the way they were. Same checks, same verified files; the store just stops requiring root it doesn't have."
    ),
    "1.0.18" to listOf(
        "The Root App Store learned to search. The hand-verified list is still there at the top, unchanged — every app on it pinned to its developer's own hash and signing key. Below it, a new search section reaches into the two big open catalogs, F-Droid and IzzyOnDroid, thousands of apps instead of a fixed list. The checks are honest about being different: a search result is verified against the hash that repo published for the file, and the install stops if the download doesn't match it. The signing certificate is read from the downloaded APK and shown in the app's details — shown, not pinned — and every result wears its repo's name so the two levels never blur."
    ),
    "1.0.17" to listOf(
        "The install gate — an outside review caught that the Module Store showed a module's signature verdict but didn't enforce it, so here is the enforcement. Right before installing, the Store now checks the signature against the exact bytes it just downloaded: a catalog module whose signature doesn't verify can't be installed at all, and a revoked release stays refused everywhere, including the update button in the Modules tab. A module you install from your own storage asks first when it isn't signed — module scripts run as root, so the warning says exactly that — and a zip claiming to be a signed Sovereign module whose signature doesn't match is refused outright, no override. Honest labeling, too: Magisk-format support is partial compatibility. The engine runs the core format; customize.sh, sepolicy.rule, boot-completed.sh, .replace files and Zygisk modules aren't supported yet, and the Store now says so up front."
    ),
    "1.0.16" to listOf(
        "Revocation — the other half of module signing. Sovereign now publishes a signed revocation list beside the module catalog. If a genuine Sovereign module ever turns out bad, that release lands on the list: the Module Store shows 'Revoked by Sovereign' with the reason and refuses to install it, and an installed copy carries the same warning on its card in the Modules tab. Nothing is uninstalled or deleted behind your back — the warning is loud, the choice stays yours. The list is signed with the same dedicated module key and checked against the key pinned in the app; a list whose signature doesn't verify is ignored entirely, and the last verified list stays on your device so a revocation still counts offline. Magisk-format modules are unchanged."
    ),
    "1.0.15" to listOf(
        "Signed modules — Sovereign's own modules are now signed with a dedicated module key, kept separate from the app's release key, and the Module Store checks the signature against the key pinned in the app. A genuine, untampered module shows 'Signed by Sovereign — signature verified'; a repacked or altered copy loses the badge and shows 'Signature does not match'; a module with no signature published says so. The code viewer shows the same verdict beside the package hash. Signing proves a module is really Sovereign's and untouched — it is not a promise that any module is safe, which is why View code exists. Magisk-format modules are unchanged."
    ),
    "1.0.14" to listOf(
        "Second Space heal — turning the space back on now also restores its standard apps (Play Store, Contacts, Files, Play services) by name. Apps hidden by an older build were invisible to the space's own app list, so the restore could never find them; naming them brings them back, and unfreeze is future-proofed against any app an older build ever hid."
    ),
    "1.0.13" to listOf(
        "Second Space, finished — the space's on/off switch now works from the space's full app list (the same list Space Home shows), so turning the space off hides its real apps — Contacts, Files, Play Store — and turning it back on restores everything the freeze recorded, including anything an older build left hidden. The rest of the 1.0.10 repair (Exit to Main Space, the title fix) is unchanged."
    ),
    "1.0.12" to listOf(
        "View code — Sovereign's own modules now open their books. In the Module Store, tap View code on a module to download its package and read every file in it before installing anything; on an installed Sovereign module, View code reads the exact files the engine holds, live. Everything is read-only, every file carries its SHA-256, and the package hash is shown as what it is — computed from the file you're reading, not a verification. Magisk-format modules are unchanged: Sovereign only opens up its own."
    ),
    "1.0.11" to listOf(
        "The Riddlebook — Sovereign's first Foxlink module, in the Modules tab: the easter-egg hunter's companion. One riddle per hidden egg, three hint tiers each (Whisper, Riddle, Nudge), and even the last tier won't hand you the answer. It's a universal reader: riddle packs are data, matched automatically to the current egg set, so future sets arrive as new pages — no app update needed."
    ),
    "1.0.2" to listOf(
        "Card Vault — keep payment cards encrypted in your Vault, ready to copy when you need one.",
        "Quick Toggles grid tidied into a neat, uniform layout."
    ),
    "1.0.3" to listOf(
        "Device Report — build a plain-text summary of your phone and app, then share or copy it in one tap.",
        "What's New — Home now shows what changed after an update, right here.",
        "Quick Toggles widget — put your toggles on the home screen."
    ),
    "1.0.4" to listOf(
        "Sideload Update Watch — link apps installed outside the Play Store to their GitHub repos and see when a different version is out.",
        "Notification Journal — a private, on-device history of recent notifications. Titles, apps, and times only.",
        "Privacy Diary — a timeline of app installs, updates, removals, and permission grants.",
        "Mic & Camera Log — which apps most recently used your camera and microphone, via the shell lane."
    ),
    "1.0.5" to listOf(
        "Automatic Vault backups — after every change, your Vault writes an encrypted backup to a folder you choose, under a passphrase you set. The newest three are kept, and the decoy vault backs itself up separately, in its own folder, saying nothing about this one."
    ),
    "1.0.6" to listOf(
        "Update banner — when a newer Sovereign is out, a banner at the top of the app says so on the first open of the day, with the download one tap away."
    ),
    "1.0.7" to listOf(
        "Recovery phrase, your choice — setting up the Vault's recovery phrase now offers \"Choose my own words\": pick from the word list, or type your own 24 words. Generated phrases stay the recommended option — random is stronger than anything a person picks."
    ),
    "1.0.10" to listOf(
        "Second Space repaired — Exit to Main Space works again, and the space's on/off switch now turns the space off and back on for real, reading the space's actual state back instead of trusting the tap. Space Home no longer hides its title under the clock."
    ),
    "1.0.9" to listOf(
        "Battery Guardian sliders — the Boost tab's Doze delays are now yours to set: drag the Light and Deep Doze sliders (the white tick marks stock), or tap a value and type exact minutes. The aggressive preset and Reset to stock stay one tap away."
    ),
    "1.0.8" to listOf(
        "Recovery 25th word — recovery setup now offers an optional extra word, set by you, that recovery asks for alongside the 24 words. A vault with one set can't be recovered by the phrase alone — that's the point of it. Skip it and recovery works exactly as before."
    )
)

fun whatsNewBaseVersion(versionName: String): String = versionName.substringBefore('-').trim()

fun whatsNewNotes(versionName: String): List<String> =
    SOVEREIGN_CHANGELOG[whatsNewBaseVersion(versionName)] ?: emptyList()

@Composable
fun WhatsNewCard() {
    val context = LocalContext.current
    val base = whatsNewBaseVersion(BuildConfig.VERSION_NAME)
    val notes = whatsNewNotes(BuildConfig.VERSION_NAME)
    if (notes.isEmpty()) return
    val prefs = remember { context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE) }
    var dismissed by remember(base) {
        mutableStateOf(prefs.getString("whatsnew_dismissed_version", "") == base)
    }
    if (dismissed) return
    InfoCard(tr(R.string.he_what_s_new_in, base)) {
        notes.forEach { note ->
            Text(
                text = "•  $note",
                color = Color.Gray,
                fontSize = 14.sp,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
        TextButton(onClick = {
            prefs.edit().putString("whatsnew_dismissed_version", base).apply()
            dismissed = true
        }) {
            Text(stringResource(R.string.got_it), color = sovereignAccent)
        }
    }
}

private suspend fun buildDeviceReport(context: Context): String {
    val batIntent = try {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    } catch (e: Exception) {
        null
    }
    val level = try {
        getBatteryLevel(context)
    } catch (e: Exception) {
        -1
    }
    val healthText = when (batIntent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1) {
        BatteryManager.BATTERY_HEALTH_GOOD -> tr(R.string.sv_good)
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> tr(R.string.sv_overheat)
        BatteryManager.BATTERY_HEALTH_DEAD -> tr(R.string.sv_dead)
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> tr(R.string.sv_over_voltage)
        BatteryManager.BATTERY_HEALTH_COLD -> tr(R.string.sv_cold)
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> tr(R.string.sv_failure)
        else -> "unknown"
    }
    val tempTenths = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
    val tempText = if (tempTenths > 0) String.format(Locale.US, "%.1f°C", tempTenths / 10f) else "unknown"

    val storageText = try {
        val stat = StatFs(Environment.getDataDirectory().path)
        val totalGb = stat.totalBytes / 1_000_000_000.0
        val freeGb = stat.availableBytes / 1_000_000_000.0
        String.format(Locale.US, "%.1f GB total · %.1f GB free", totalGb, freeGb)
    } catch (e: Exception) {
        "unknown"
    }

    val slotText = try {
        when (RootShell.execute("getprop ro.boot.slot_suffix").trim()) {
            "_a" -> "A"
            "_b" -> "B"
            else -> "unknown"
        }
    } catch (e: Exception) {
        "unknown"
    }

    val model = Build.MODEL?.takeIf { it.isNotBlank() } ?: "unknown"
    val manufacturer = Build.MANUFACTURER?.takeIf { it.isNotBlank() } ?: "unknown"
    val androidVersion = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() } ?: "unknown"
    val androidBuild = Build.DISPLAY?.takeIf { it.isNotBlank() } ?: "unknown"
    val levelText = if (level >= 0) "$level%" else "unknown"

    return listOf(
        "Sovereign Device Report",
        "Device: $model",
        "Manufacturer: $manufacturer",
        "Android: $androidVersion ($androidBuild)",
        "App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        "Battery: $levelText · Health: $healthText · Temp: $tempText",
        "Storage: $storageText",
        "Boot slot: $slotText"
    ).joinToString("\n")
}

@Composable
fun DeviceReportCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<String?>(null) }
    var building by remember { mutableStateOf(false) }
    InfoCard(stringResource(R.string.lbl_device_report)) {
        Text(
            text = stringResource(R.string.a_plain_text_summary_of_this_phone_and_app_handy),
            color = Color.Gray,
            fontSize = 14.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = {
                if (!building) {
                    building = true
                    scope.launch {
                        report = try {
                            buildDeviceReport(context)
                        } catch (e: Exception) {
                            tr(R.string.he_could_not_build_the_report_on)
                        }
                        building = false
                    }
                }
            }
        ) {
            Text(if (building) tr(R.string.he_building) else if (report == null) tr(R.string.auto_build_report) else tr(R.string.auto_rebuild_report))
        }
        report?.let { text ->
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = text,
                color = Color(0xFFD1D5DB),
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace
            )
            FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    context.startActivity(Intent.createChooser(send, tr(R.string.hx_share_device_report)))
                }) {
                    Text(stringResource(R.string.share), color = sovereignAccent)
                }
                TextButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Sovereign device report", text))
                    Toast.makeText(context, context.getString(R.string.report_copied), Toast.LENGTH_SHORT).show()
                }) {
                    Text(stringResource(R.string.copy), color = sovereignAccent)
                }
            }
        }
    }
    // Stock-lane round (1.0.4): the four no-root features live under the
    // Device Report card on both Home variants.
    StockLaneCards()
}

package com.sovereign.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.Color

/**
 * The Foxgate as the phone's power menu. Sovereign's System UI hook (the Zygisk
 * module in module/powermenu-zygisk) opens this when the power button is held.
 * Same Foxgate as Home, plus Power off and "Phone menu", which hands back to
 * Android's own menu (Emergency, Lockdown and the rest).
 *
 * On the lock screen: with a Sovereign lock code set (PowerMenuLock), the Foxgate
 * opens but every action asks for the code first, and "Phone menu" becomes a direct
 * Emergency button (Android's menu would offer Power off without the code). With no
 * code set, the lock screen gets Android's own menu.
 *
 * The activity ships disabled: the hook's startActivity fails and Android's menu
 * shows, until the user turns the Foxgate power menu on (PowerMenuIntegration).
 */
private const val EMERGENCY_SPELL = "@emergency"

class PowerMenuActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        val wrapped = try { AutoTranslate.wrap(LocaleHelper.wrap(newBase)) } catch (e: Exception) { newBase }
        super.attachBaseContext(wrapped)
        L10n.init(wrapped)   // tr() needs a context; this screen can be the first one in the process
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val locked = getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
        if (locked && !PowerMenuLock.hasCode(this)) {
            PowerMenuIntegration.showStockMenu(this)
            finish()
            return
        }
        if (locked) setShowWhenLocked(true)
        loadSavedLook(applicationContext)
        setContent {
            val theme = currentTheme()
            val secondary = PowerMenuPresets.chosen(this)?.secondary ?: theme.secondaryAccent
            FoxgateSession(
                accentColor = theme.accent,
                secondaryColor = theme.secondaryAccent,
                onClose = { finish() },
                spellsBefore = listOf(
                    FoxgateSpellData(tr(R.string.pm_power_off), "reboot -p", "🔌", Color(0xFFEF4444), isDanger = false)
                ),
                spellsAfter = listOf(
                    if (locked) FoxgateSpellData(tr(R.string.pml_emergency), EMERGENCY_SPELL, "🆘", Color(0xFFEF4444), isDanger = false)
                    else FoxgateSpellData(tr(R.string.pm_phone_menu), PowerMenuIntegration.STOCK_SPELL, "📱", secondary, isDanger = false)
                ),
                onSpecial = { spell ->
                    if (spell == EMERGENCY_SPELL) openEmergencyDialer() else PowerMenuIntegration.showStockMenu(this)
                    finish()
                },
                locked = locked
            )
        }
    }

    private fun openEmergencyDialer() {
        try {
            // The emergency dialer every Android phone ships; it shows over the lock screen.
            startActivity(Intent("com.android.phone.EmergencyDialer.DIAL").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            PowerMenuIntegration.showStockMenu(this)   // Android's menu has Emergency too
        }
    }

    // Leaving it (home, another app) closes it, like the stock menu.
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish()
    }
}

/** Accent and interface style as the user saved them, for screens opened on their own. */
internal fun loadSavedLook(context: Context) {
    val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    val savedAccent = prefs.getString("custom_accent_hex", null)
    if (!savedAccent.isNullOrBlank()) {
        try {
            sovereignAccent = Color(android.graphics.Color.parseColor(savedAccent))
        } catch (e: Exception) {}
    }
    currentInterfaceStyle = prefs.getString("interface_style", "classic") ?: "classic"
    CustomUiStore.load(context)
}

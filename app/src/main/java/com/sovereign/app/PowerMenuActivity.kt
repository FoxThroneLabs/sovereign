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
 * module in module/powermenu-zygisk) opens this when the power button is held on an
 * unlocked phone. Same Foxgate as Home, plus Power off and "Phone menu", which hands
 * back to Android's own menu (Emergency, Lockdown and the rest).
 *
 * The activity ships disabled: the hook's startActivity fails and Android's menu
 * shows, until the user turns the Foxgate power menu on (PowerMenuIntegration).
 */
class PowerMenuActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        val wrapped = try { AutoTranslate.wrap(LocaleHelper.wrap(newBase)) } catch (e: Exception) { newBase }
        super.attachBaseContext(wrapped)
        L10n.init(wrapped)   // tr() needs a context; this screen can be the first one in the process
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadSavedLook(applicationContext)
        setContent {
            val theme = currentTheme()
            FoxgateSession(
                accentColor = theme.accent,
                secondaryColor = theme.secondaryAccent,
                onClose = { finish() },
                spellsBefore = listOf(
                    FoxgateSpellData(tr(R.string.pm_power_off), "reboot -p", "🔌", Color(0xFFEF4444), isDanger = false, isHold = false)
                ),
                spellsAfter = listOf(
                    FoxgateSpellData(tr(R.string.pm_phone_menu), PowerMenuIntegration.STOCK_SPELL, "📱", theme.secondaryAccent, isDanger = false, isHold = false)
                ),
                onSpecial = {
                    PowerMenuIntegration.showStockMenu(this)
                    finish()
                }
            )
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

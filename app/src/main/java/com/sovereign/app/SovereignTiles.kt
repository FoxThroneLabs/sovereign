package com.sovereign.app

// Quick Settings tiles (Dec 4, 2026): two tiles the user can add to the
// QS panel - "Sovereign" opens the app, "App Guardian" opens the app too
// (the app has no deep-link extra for landing on a specific card, so the
// Guardian tile is a launcher, not a shortcut into the Guardian screen).
// Both tiles only fire an activity launch and swallow every failure, so
// they cannot crash when the app process is cold.

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

private fun launchSovereignApp(service: TileService) {
    try {
        val intent = service.packageManager.getLaunchIntentForPackage(service.packageName)
            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) } ?: return
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(
                service, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            service.startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            service.startActivityAndCollapse(intent)
        }
    } catch (e: Exception) {
        // A tile must never take the QS panel down with it.
    }
}

class SovereignTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        try {
            qsTile?.let { tile ->
                tile.state = Tile.STATE_ACTIVE
                tile.updateTile()
            }
        } catch (e: Exception) { }
    }

    override fun onClick() {
        super.onClick()
        launchSovereignApp(this)
    }
}

class GuardianTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        try {
            qsTile?.let { tile ->
                tile.state = Tile.STATE_ACTIVE
                tile.updateTile()
            }
        } catch (e: Exception) { }
    }

    override fun onClick() {
        super.onClick()
        launchSovereignApp(this)
    }
}

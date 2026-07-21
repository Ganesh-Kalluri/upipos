package com.example.upipos.widget

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.example.upipos.connectivity.ProxyService

/**
 * Quick Settings tile for toggling the UPIPOS hotspot on/off.
 * Appears in the notification shade pull-down panel.
 */
class HotspotTileService : TileService() {

    companion object {
        private const val TAG = "HotspotTile"
    }

    override fun onStartListening() {
        super.onStartListening()
        val prefs = getSharedPreferences("UpiPosHotspotPrefs", MODE_PRIVATE)
        val isActive = prefs.getBoolean("hotspot_active", false)
        qsTile?.apply {
            state = if (isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = if (isActive) "Hotspot ON" else "Hotspot OFF"
            subtitle = if (isActive) "Tap to stop" else "Tap to start"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val prefs = getSharedPreferences("UpiPosHotspotPrefs", MODE_PRIVATE)
        val isActive = prefs.getBoolean("hotspot_active", false)

        val intent = Intent(this, ProxyService::class.java)
        if (isActive) {
            intent.action = "STOP"
            startService(intent)
            qsTile?.apply {
                state = Tile.STATE_INACTIVE
                label = "Hotspot OFF"
                subtitle = "Tap to start"
                updateTile()
            }
        } else {
            intent.action = "START"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            qsTile?.apply {
                state = Tile.STATE_ACTIVE
                label = "Hotspot ON"
                subtitle = "Tap to stop"
                updateTile()
            }
        }
        Log.i(TAG, "Tile toggled: wasActive=$isActive")
    }
}

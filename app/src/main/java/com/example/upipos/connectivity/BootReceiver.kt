package com.example.upipos.connectivity

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

/**
 * BroadcastReceiver to launch UPIPOS hotspot sharing automatically
 * on system boot if the auto-start setting is enabled.
 */
class BootReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "BootReceiver"
        private const val PREFS_NAME = "UpiPosHotspotPrefs"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val autoStart = prefs.getBoolean("auto_start_boot", false)
            if (autoStart) {
                Log.i(TAG, "Device booted, auto-starting hotspot service...")
                val serviceIntent = Intent(context, ProxyService::class.java).apply {
                    action = "START"
                }
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(serviceIntent)
                    } else {
                        context.startService(serviceIntent)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to auto-start service: ${e.message}")
                }
            }
        }
    }
}

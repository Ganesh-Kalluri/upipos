package com.example.upipos.connectivity

import android.content.Context
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.os.Looper
import android.util.Log

/**
 * Helper to register Wi-Fi Direct Local Services using DNS-SD.
 * Advertises active SSID and passphrase credentials to nearby devices.
 */
object P2pDnsHelper {
    private const val TAG = "P2pDnsHelper"

    /** Register local service advertising SSID and passphrase. */
    fun startRegistration(
        context: Context,
        ssid: String,
        pass: String,
        listener: WifiP2pManager.ActionListener? = null
    ) {
        try {
            val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager ?: return
            val channel = manager.initialize(context, Looper.getMainLooper(), null)
            manager.clearLocalServices(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    val record = mapOf("name" to ssid, "pass" to pass)
                    val serviceInfo = WifiP2pDnsSdServiceInfo.newInstance(ssid, "_ipp._tcp", record)
                    manager.addLocalService(channel, serviceInfo, listener)
                    Log.i(TAG, "Local DNS service registered for SSID: $ssid")
                }
                override fun onFailure(reason: Int) {
                    Log.e(TAG, "Failed to clear local services: $reason")
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "Error registering DNS service: ${e.message}")
        }
    }

    /** Cancel and clear active local DNS service registrations. */
    fun cancelP2p(context: Context) {
        try {
            val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager ?: return
            val channel = manager.initialize(context, Looper.getMainLooper(), null)
            manager.clearLocalServices(channel, null)
            Log.i(TAG, "Local DNS services cleared")
        } catch (e: Exception) {
            Log.e(TAG, "Error cancelling P2P DNS service: ${e.message}")
        }
    }
}

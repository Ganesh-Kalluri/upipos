package com.example.upipos.connectivity

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TrafficStats
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.core.app.NotificationCompat
import com.example.upipos.MainActivity
import com.example.upipos.connectivity.nio.NioRouter
import com.example.upipos.connectivity.sstp.SstpVpnServer
import com.example.upipos.connectivity.sstp.WindowsSetupServer
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground service that manages:
 * - Wi-Fi Direct (P2P) group creation with custom SSID/passphrase/band
 * - HTTP Proxy Server on port 8282
 * - SOCKS5 Proxy Server on port 8181
 * - NIO NAT Router for transparent internet sharing
 * - Cellular network binding
 * - Idle timeout auto-shutdown
 * - Real-time speed/stats notification
 * - Per-device data tracking
 * - Wake lock and Wi-Fi lock
 */
class ProxyService : Service() {

    companion object {
        private const val TAG = "ProxyService"
        private const val NOTIFICATION_ID = 2
        private const val CHANNEL_ID = "proxy_service_channel"
        private const val PREFS_NAME = "UpiPosHotspotPrefs"
        private const val STATS_UPDATE_INTERVAL = 1000L   // 1 second
        private const val IDLE_TIMEOUT_MS = 600000L       // 10 minutes
        private const val HOTSPOT_RETRY_COUNT = 4
        private const val HOTSPOT_RETRY_DELAY_MS = 1000L
        const val HTTP_PROXY_PORT = 8282
        const val SOCKS5_PORT = 8181

        @Volatile var boundNetwork: Network? = null
    }

    private val binder = LocalBinder()
    private var proxyServer: LocalProxyServer? = null
    private var socks5Server: Socks5Server? = null
    private var nioRouter: NioRouter? = null
    private var sstpServer: SstpVpnServer? = null
    private var windowsSetupServer: WindowsSetupServer? = null
    private var webDashboard: WebDashboardServer? = null
    private var terminalWebServer: TerminalWebServer? = null
    private var p2pManager: WifiP2pManager? = null
    private var p2pChannel: WifiP2pManager.Channel? = null
    private var p2pGroupListener: WifiP2pManager.GroupInfoListener? = null

    // Wake lock and Wi-Fi lock
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null

    // Stats handler
    private var statsThread: HandlerThread? = null
    private var statsHandler: Handler? = null
    private var baselineTx = 0L
    private var baselineRx = 0L
    private var lastTxValue = 0L
    private var statsEnabled = false

    // Idle timer
    private var idleTimerEnabled = false
    private val idleRunnable = Runnable {
        Log.i(TAG, "Idle timeout reached — stopping hotspot")
        stopSharing()
        stopSelf()
    }

    // Cellular network binding
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    // Screen receiver
    private var screenReceiver: BroadcastReceiver? = null

    // Connected devices
    private val connectedDevicesList = mutableStateListOf<String>()
    private var deviceCount = 0

    // Per-device data tracking
    private val deviceDataMap = HashMap<String, Long>()

    inner class LocalBinder : Binder() {
        fun getService(): ProxyService = this@ProxyService
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "ProxyService Created")
        createNotificationChannels()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                createNotification("Starting hotspot...", 0, ""),
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, createNotification("Starting hotspot...", 0, ""))
        }

        // Initialize Wi-Fi P2P
        p2pManager = getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        p2pChannel = p2pManager?.initialize(this, mainLooper, null)

        p2pGroupListener = WifiP2pManager.GroupInfoListener { group ->
            if (group != null && group.isGroupOwner) {
                val clients = group.clientList
                val newCount = clients.size
                connectedDevicesList.clear()
                for (device in clients) {
                    connectedDevicesList.add("${device.deviceName} (${device.deviceAddress})")
                }
                // Persist actual SSID/passphrase
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putString("actual_ssid", group.networkName)
                    .putString("actual_pass", group.passphrase)
                    .apply()

                // Register DNS-SD local service for auto-discovery
                P2pDnsHelper.startRegistration(this@ProxyService, group.networkName, group.passphrase)

                // Idle timer management
                if (idleTimerEnabled) {
                    if (newCount == 0 && deviceCount > 0) {
                        // All devices disconnected — start idle timer
                        statsHandler?.postDelayed(idleRunnable, IDLE_TIMEOUT_MS)
                        Log.i(TAG, "Idle timer started (10 minutes)")
                    } else if (newCount > 0) {
                        // Device connected — cancel idle timer
                        statsHandler?.removeCallbacks(idleRunnable)
                        Log.i(TAG, "Idle timer cancelled — device connected")
                    }
                }
                deviceCount = newCount
                updateNotificationRealtime()
            } else {
                connectedDevicesList.clear()
                deviceCount = 0
                updateNotificationRealtime()
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .remove("actual_ssid")
                    .remove("actual_pass")
                    .apply()
            }
        }

        // Acquire wake lock
        acquireWakeLock()

        // Setup stats handler thread
        statsThread = HandlerThread("ProxyStatsThread").also { it.start() }
        statsHandler = Handler(statsThread!!.looper)

        // Register screen on/off receiver
        registerScreenReceiver()
    }

    // --- Sharing Lifecycle ---

    fun startSharing() {
        val channel = p2pChannel ?: return
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // Read settings
        val rawName = prefs.getString("hotspot_name", "Hotspot") ?: "Hotspot"
        val pass = prefs.getString("hotspot_pass", "87654321") ?: "87654321"
        val bandwidth = prefs.getString("hotspot_bandwidth", "auto") ?: "auto"
        idleTimerEnabled = prefs.getBoolean("idle_timeout", false)
        val bindMobileData = prefs.getBoolean("bind_mobile_data", false)
        val keepAwake = prefs.getBoolean("keep_awake", false)
        val showUsageNotif = prefs.getBoolean("usage_notification", false)

        // Start proxy servers
        if (proxyServer == null) {
            proxyServer = LocalProxyServer(HTTP_PROXY_PORT)
            proxyServer?.start()
        }
        if (socks5Server == null) {
            socks5Server = Socks5Server(SOCKS5_PORT)
            socks5Server?.start()
        }

        // Start NIO Router
        if (nioRouter == null) {
            try {
                nioRouter = NioRouter(null, NioRouter.RouterMode.LOCAL_ROUTER)
                nioRouter?.start()
                NioRouter.resetCounters()
                Log.i(TAG, "NIO Router started in LOCAL_ROUTER mode")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start NIO Router: ${e.message}")
            }
        }

        // Start SSTP VPN Server
        if (sstpServer == null) {
            try {
                sstpServer = SstpVpnServer(8383)
                sstpServer?.start()
                Log.i(TAG, "SSTP VPN Server started on port 8383")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start SSTP server: ${e.message}")
            }
        }

        // Start Windows Setup Server
        if (windowsSetupServer == null) {
            windowsSetupServer = WindowsSetupServer(7777)
            windowsSetupServer?.start()
        }

        // Start Web Dashboard
        if (webDashboard == null) {
            webDashboard = WebDashboardServer(4444)
            webDashboard?.ssid = "DIRECT-NS-$rawName"
            webDashboard?.password = pass
            webDashboard?.start()
        }

        // Start Terminal Web Server
        if (terminalWebServer == null) {
            terminalWebServer = TerminalWebServer(this, 5555)
            terminalWebServer?.start()
        }

        // Wi-Fi lock for keep awake
        if (keepAwake) acquireWifiLock()

        // Bind to cellular network
        if (bindMobileData) bindToCellular()

        // Create Wi-Fi Direct group with retry
        createGroupWithRetry(channel, rawName, pass, bandwidth)

        prefs.edit().putBoolean("hotspot_active", true).apply()

        // Start stats updates
        startStatsUpdates()
    }

    /** Create Wi-Fi Direct group with retry mechanism (up to 4 attempts). */
    private fun createGroupWithRetry(
        channel: WifiP2pManager.Channel,
        rawName: String, pass: String, bandwidth: String
    ) {
        val success = AtomicBoolean(false)
        val attempts = HOTSPOT_RETRY_COUNT

        Thread {
            for (attempt in 1..attempts) {
                if (success.get()) break
                Log.i(TAG, "Hotspot creation attempt $attempt/$attempts")

                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val builder = WifiP2pConfig.Builder()
                            .setNetworkName("DIRECT-NS-$rawName")
                            .setPassphrase(pass)

                        // Apply band selection
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            when (bandwidth) {
                                "2ghz" -> builder.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_2GHZ)
                                "5ghz" -> builder.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                                else -> builder.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
                            }
                        }

                        val config = builder.build()
                        p2pManager?.createGroup(channel, config, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                Log.i(TAG, "Wi-Fi Direct group created successfully (attempt $attempt)")
                                success.set(true)
                            }
                            override fun onFailure(reason: Int) {
                                Log.e(TAG, "Group creation failed (attempt $attempt): reason=$reason")
                            }
                        })
                    } else {
                        p2pManager?.createGroup(channel, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                success.set(true)
                                Log.i(TAG, "Fallback group created (attempt $attempt)")
                            }
                            override fun onFailure(reason: Int) {
                                Log.e(TAG, "Fallback group failed (attempt $attempt): reason=$reason")
                            }
                        })
                    }
                } catch (e: SecurityException) {
                    Log.e(TAG, "SecurityException: ${e.message}")
                }

                if (attempt < attempts && !success.get()) {
                    Thread.sleep(HOTSPOT_RETRY_DELAY_MS)
                }
            }

            if (!success.get()) {
                Log.e(TAG, "All $attempts hotspot creation attempts failed")
            }
        }.start()
    }

    fun stopSharing() {
        // Stop stats
        stopStatsUpdates()

        // Stop servers
        proxyServer?.stop(); proxyServer = null
        socks5Server?.stop(); socks5Server = null
        nioRouter?.shutdown(); nioRouter = null
        sstpServer?.stop(); sstpServer = null
        windowsSetupServer?.stop(); windowsSetupServer = null
        webDashboard?.stop(); webDashboard = null
        terminalWebServer?.stop(); terminalWebServer = null

        connectedDevicesList.clear()
        deviceCount = 0

        // Unbind cellular
        unbindCellular()

        // Release Wi-Fi lock
        releaseWifiLock()

        // Remove P2P group
        val channel = p2pChannel ?: return
        try {
            p2pManager?.removeGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() { Log.i(TAG, "Wi-Fi Direct group removed") }
                override fun onFailure(reason: Int) { Log.e(TAG, "Failed to remove group: $reason") }
            })
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException during group removal: ${e.message}")
        }

        // Cancel P2P DNS services
        P2pDnsHelper.cancelP2p(this)

        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("hotspot_active", false).apply()
    }

    fun getConnectedDevices(): List<String> = connectedDevicesList.toList()

    fun requestGroupUpdate() {
        val channel = p2pChannel ?: return
        try {
            p2pManager?.requestGroupInfo(channel, p2pGroupListener)
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission missing for requestGroupInfo: ${e.message}")
        }
    }

    fun getDeviceCount(): Int = deviceCount

    fun getCurrentSpeedKBps(): Pair<Long, Long> {
        val uid = Process.myUid()
        val tx = TrafficStats.getUidTxBytes(uid)
        val rx = TrafficStats.getUidRxBytes(uid)
        return Pair(
            ((tx - baselineTx) / 1024),
            ((rx - baselineRx) / 1024)
        )
    }

    // --- Cellular Network Binding ---

    private fun bindToCellular() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                verifyAndBindNetwork(cm, network)
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                verifyAndBindNetwork(cm, network)
            }
            override fun onLost(network: Network) {
                boundNetwork = null
                Log.i(TAG, "Cellular network lost")
            }
        }

        try {
            cm.requestNetwork(request, networkCallback!!)
            Log.i(TAG, "Cellular network binding requested")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to request cellular network: ${e.message}")
        }
    }

    private fun verifyAndBindNetwork(cm: ConnectivityManager, network: Network) {
        Thread {
            try {
                val socket = network.socketFactory.createSocket("www.google.com", 443)
                socket.close()
                boundNetwork = network
                Log.i(TAG, "Cellular network bound and verified")
            } catch (e: Exception) {
                boundNetwork = null
                Log.w(TAG, "Cellular network verification failed: ${e.message}")
            }
        }.start()
    }

    private fun unbindCellular() {
        networkCallback?.let {
            try {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(it)
            } catch (_: Exception) {}
        }
        networkCallback = null
        boundNetwork = null
    }

    // --- Stats / Notification Updates ---

    private fun startStatsUpdates() {
        val uid = Process.myUid()
        baselineTx = TrafficStats.getUidTxBytes(uid)
        baselineRx = TrafficStats.getUidRxBytes(uid)
        lastTxValue = baselineTx + baselineRx
        statsEnabled = true
        statsHandler?.post(statsUpdateRunnable)
    }

    private fun stopStatsUpdates() {
        statsEnabled = false
        statsHandler?.removeCallbacks(statsUpdateRunnable)
        statsHandler?.removeCallbacks(idleRunnable)
    }

    private val statsUpdateRunnable = object : Runnable {
        override fun run() {
            if (!statsEnabled) return
            val uid = Process.myUid()
            val tx = TrafficStats.getUidTxBytes(uid)
            val rx = TrafficStats.getUidRxBytes(uid)

            // Tethered data (approximate)
            val tetheredBytes = ((rx - baselineRx) + (tx - baselineTx)) / 2
            val tetheredMB = tetheredBytes / (1024.0 * 1024.0)

            // Speed calculation (bytes/sec since last update)
            val currentTotal = tx + rx
            val speedBps = currentTotal - lastTxValue
            lastTxValue = currentTotal
            val speedStr = if (speedBps < 1048576) {
                "%.1f KB/s".format(speedBps / 1024.0)
            } else {
                "%.2f MB/s".format(speedBps / (1024.0 * 1024.0))
            }

            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val dataLimitMB = prefs.getLong("data_limit_mb", 0L)
            if (dataLimitMB > 0L && tetheredMB >= dataLimitMB) {
                Log.w(TAG, "Data limit reached ($dataLimitMB MB) — stopping hotspot")
                stopSharing()
                
                val limitNotif = NotificationCompat.Builder(this@ProxyService, "proxy_error_channel")
                    .setContentTitle("Hotspot Data Limit Reached")
                    .setContentText("Hotspot stopped automatically after sharing $dataLimitMB MB.")
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .build()
                getSystemService(NotificationManager::class.java).notify(3, limitNotif)

                stopSelf()
                return
            }

            // Update notification
            val content = "Devices: $deviceCount | Data: ${"%.1f".format(tetheredMB)} MB"
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, createNotification(content, -1, speedStr))

            // Schedule next update
            if (statsEnabled) {
                statsHandler?.postDelayed(this, STATS_UPDATE_INTERVAL)
            }
        }
    }

    // --- Wake Lock / Wi-Fi Lock ---

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "UpiPos:ProxyWakeLock").apply {
            setReferenceCounted(false)
            acquire(3600000L) // 1 hour
        }
        Log.i(TAG, "Wake lock acquired")
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) it.release()
        }
        wakeLock = null
    }

    private fun acquireWifiLock() {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        wifiLock = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "UpiPos:WifiLock").apply {
            acquire()
        }
        Log.i(TAG, "Wi-Fi lock acquired")
    }

    private fun releaseWifiLock() {
        wifiLock?.let {
            if (it.isHeld) it.release()
        }
        wifiLock = null
    }

    // --- Screen On/Off Receiver ---

    private fun registerScreenReceiver() {
        screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        // Pause stats to save battery
                        statsHandler?.removeCallbacks(statsUpdateRunnable)
                        Log.d(TAG, "Screen off — pausing stats")
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        // Resume stats
                        if (statsEnabled) {
                            statsHandler?.post(statsUpdateRunnable)
                        }
                        Log.d(TAG, "Screen on — resuming stats")
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        registerReceiver(screenReceiver, filter)
    }

    // --- Service Lifecycle ---

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "START" -> startSharing()
            "STOP" -> { stopSharing(); stopSelf() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopSharing()
        releaseWakeLock()
        releaseWifiLock()
        screenReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }
        statsThread?.quitSafely()
        super.onDestroy()
        Log.i(TAG, "ProxyService destroyed")
    }

    // --- Notifications ---

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Hotspot Proxy Service", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Shows hotspot status, speed, and connected devices" }
            val errorChannel = NotificationChannel(
                "proxy_error_channel", "Hotspot Errors", NotificationManager.IMPORTANCE_HIGH
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
            nm.createNotificationChannel(errorChannel)
        }
    }

    private fun createNotification(content: String, progress: Int, subtext: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent, PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, ProxyService::class.java).apply { action = "STOP" }
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("UPIPOS Hotspot Active")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setAutoCancel(false)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)

        if (subtext.isNotEmpty()) {
            builder.setSubText(subtext)
        }
        if (progress >= 0) {
            builder.setProgress(100, progress, false)
        }

        return builder.build()
    }

    private fun updateNotificationRealtime() {
        val uid = android.os.Process.myUid()
        val tx = TrafficStats.getUidTxBytes(uid)
        val rx = TrafficStats.getUidRxBytes(uid)
        val tetheredBytes = ((rx - baselineRx) + (tx - baselineTx)) / 2
        val tetheredMB = tetheredBytes / (1024.0 * 1024.0)

        val content = "Devices: $deviceCount | Data: ${"%.1f".format(tetheredMB)} MB"
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, createNotification(content, -1, ""))
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "Task removed from Recents — scheduling service restart")
        val restartServiceIntent = Intent(applicationContext, this.javaClass).apply {
            action = "START"
            `package` = packageName
        }
        val restartServicePendingIntent = PendingIntent.getService(
            applicationContext,
            1,
            restartServiceIntent,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarmService = applicationContext.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
        try {
            alarmService.set(
                android.app.AlarmManager.ELAPSED_REALTIME,
                android.os.SystemClock.elapsedRealtime() + 1000,
                restartServicePendingIntent
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to schedule restart alarm: ${e.message}")
        }
        super.onTaskRemoved(rootIntent)
    }
}

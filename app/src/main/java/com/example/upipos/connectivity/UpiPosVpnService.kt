package com.example.upipos.connectivity

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.upipos.MainActivity
import com.example.upipos.connectivity.nio.NioRouter
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel

/**
 * VPN Client Service for UPIPOS.
 * Creates a TUN interface that captures ALL device traffic and tunnels
 * it through the SOCKS5 proxy on the Wi-Fi Direct group owner (host phone).
 *
 * This eliminates the need for manual proxy configuration on client devices.
 *
 * Ported from NetShare's vpn.java.
 */
class UpiPosVpnService : VpnService() {

    companion object {
        private const val TAG = "UpiPosVpn"
        private const val VPN_NOTIFICATION_ID = 3
        private const val CHANNEL_ID = "vpn_service_channel"
        const val EXTRA_GATEWAY = "gateway"
        const val EXTRA_SOCKS_PORT = "socks_port"
        const val EXTRA_LOCAL_ADDR = "local_addr"

        @Volatile var isRunning = false
        @Volatile var myAddr = "192.168.49.2"
        @Volatile var myGate = "192.168.49.1"
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private var vpnThread: Thread? = null
    private var nioRouter: NioRouter? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val vpnProtect = object : NioRouter.VpnProtect {
        override fun protectSocket(socket: Socket): Boolean = protect(socket)
        override fun protectDatagramChannel(channel: DatagramChannel): Boolean {
            return protect(channel.socket())
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            stopVpn()
            return START_NOT_STICKY
        }

        myGate = intent?.getStringExtra(EXTRA_GATEWAY) ?: "192.168.49.1"
        myAddr = intent?.getStringExtra(EXTRA_LOCAL_ADDR) ?: "192.168.49.2"
        val socksPort = intent?.getIntExtra(EXTRA_SOCKS_PORT, 8181) ?: 8181

        startVpn(socksPort)
        return START_STICKY
    }

    private fun startVpn(socksPort: Int) {
        if (isRunning) return
        isRunning = true

        // Acquire wake lock
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "UpiPos:VpnWakeLock").apply {
            setReferenceCounted(true)
            acquire(3600000L)
        }

        // Start foreground
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                VPN_NOTIFICATION_ID,
                createNotification("VPN Connected to $myGate"),
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(VPN_NOTIFICATION_ID, createNotification("VPN Connected to $myGate"))
        }

        vpnThread = Thread {
            try {
                runVpnTunnel(socksPort)
            } catch (e: InterruptedException) {
                Log.i(TAG, "VPN thread interrupted")
            } catch (e: Exception) {
                Log.e(TAG, "VPN error: ${e.message}", e)
            } finally {
                cleanupVpn()
            }
        }.apply {
            name = "UpiPosVpnThread"
            isDaemon = true
            start()
        }

        // Monitor network changes
        listenNetworkChanges()
    }

    private fun runVpnTunnel(socksPort: Int) {
        // Derive local TUN address from WiFi Direct address
        // 192.168.49.X → 10.10.49.X
        val octets = myAddr.split(".")
        val localAddr4 = "10.10.${octets.getOrElse(2) { "49" }}.${octets.getOrElse(3) { "2" }}"

        Log.i(TAG, "Starting VPN tunnel: local=$localAddr4, gateway=$myGate, socks=$socksPort")

        // Build TUN interface
        val builder = Builder()
            .setSession("UpiPosVpn")
            .setMtu(10000)
            .addAddress(localAddr4, 32)
            .addDnsServer("8.8.8.8")
            .addDnsServer("8.8.4.4")
            .setBlocking(true)
            .addRoute("0.0.0.0", 0) // Capture all IPv4

        // IPv6 detection — test through SOCKS5
        var hasIpv6 = false
        try {
            val proxy = java.net.Proxy(java.net.Proxy.Type.SOCKS, InetSocketAddress(myGate, socksPort))
            val testSocket = Socket(proxy)
            testSocket.connect(InetSocketAddress("2001:4860:4802:38::223", 443), 1000)
            testSocket.close()
            hasIpv6 = true
            Log.i(TAG, "IPv6 available through SOCKS5 proxy")
        } catch (_: Exception) {
            Log.i(TAG, "IPv6 not available")
        }

        if (hasIpv6) {
            try {
                val localAddr6 = InetAddress.getByName("2001:db8:122:344::192.168.${octets.getOrElse(2) { "49" }}.${octets.getOrElse(3) { "2" }}")
                builder.addAddress(localAddr6, 128)
                    .addDnsServer("2001:4860:4860::8888")
                    .addDnsServer("2001:4860:4860::8844")
                    .addRoute("2000::", 3)
            } catch (_: Exception) {}
        }

        // Route exclusion based on API level
        if (Build.VERSION.SDK_INT >= 33) {
            // API 33+: Exclude gateway subnet
            try {
                builder.excludeRoute(android.net.IpPrefix(InetAddress.getByName(myGate), 24))
            } catch (_: Exception) {}
            builder.setHttpProxy(ProxyInfo.buildDirectProxy(myGate, socksPort))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // API 29-32: Exclude own package
            try {
                builder.addDisallowedApplication(packageName)
            } catch (_: Exception) {}
            builder.setHttpProxy(ProxyInfo.buildDirectProxy(myGate, socksPort))
        }

        // Establish TUN
        vpnInterface = builder.establish() ?: throw Exception("Failed to establish VPN interface")
        Log.i(TAG, "TUN interface established")

        val fin = FileInputStream(vpnInterface!!.fileDescriptor)
        val fout = FileOutputStream(vpnInterface!!.fileDescriptor)
        val vInput = fin.channel
        val vOutput = fout.channel

        // Create NIO router in VPN mode with TUN write callback
        nioRouter = NioRouter(
            packetWriter = { buf -> vOutput.write(buf) },
            mode = NioRouter.RouterMode.LOCAL_VPN
        )
        nioRouter!!.initVpnMode(vpnProtect, InetSocketAddress(myGate, socksPort))
        nioRouter!!.start()
        NioRouter.resetCounters()

        Log.i(TAG, "NIO Router started in VPN mode, SOCKS5 proxy: $myGate:$socksPort")

        // Main TUN reading loop (blocking)
        var buf = nioRouter!!.acquireBuffer()
        while (vInput.read(buf) > 0 && !Thread.currentThread().isInterrupted) {
            if (nioRouter!!.isInterrupted) throw Exception("NIO Router stopped")
            buf.flip()
            nioRouter!!.enqueuePacket(buf)
            buf = nioRouter!!.acquireBuffer()
        }
    }

    private fun stopVpn() {
        isRunning = false
        vpnThread?.interrupt()
    }

    private fun cleanupVpn() {
        isRunning = false
        nioRouter?.shutdown()
        nioRouter = null
        vpnInterface?.close()
        vpnInterface = null

        // Release wake lock
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null

        // Unregister network callback
        networkCallback?.let {
            try {
                val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(it)
            } catch (_: Exception) {}
        }
        networkCallback = null

        stopForeground(true)
        stopSelf()
        Log.i(TAG, "VPN cleaned up")
    }

    private fun listenNetworkChanges() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()

            networkCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) {
                    Log.w(TAG, "Wi-Fi network lost — stopping VPN")
                    vpnThread?.interrupt()
                }
            }
            try {
                cm.registerNetworkCallback(request, networkCallback!!)
            } catch (_: Exception) {}
        }
    }

    override fun onRevoke() {
        Log.w(TAG, "VPN permission revoked")
        stopVpn()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpn()
        super.onDestroy()
    }

    // --- Notification ---

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "VPN Service", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun createNotification(content: String): android.app.Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = Intent(this, UpiPosVpnService::class.java).apply { action = "STOP" }
        val stopPi = PendingIntent.getService(this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("UPIPOS VPN Active")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(pi)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", stopPi)
            .build()
    }
}

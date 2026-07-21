package com.example.upipos.connectivity

import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Local web dashboard server on port 4444.
 * Serves an HTML dashboard showing hotspot status, connection info,
 * connected devices, and data usage.
 */
class WebDashboardServer(private val port: Int = 4444) {

    companion object {
        private const val TAG = "WebDashboard"
    }

    private var serverSocket: ServerSocket? = null
    private val threadPool = Executors.newCachedThreadPool()
    @Volatile private var isRunning = false

    // Externally set data
    @Volatile var ssid: String = ""
    @Volatile var password: String = ""
    @Volatile var connectedDevices: List<String> = emptyList()
    @Volatile var uploadMB: Double = 0.0
    @Volatile var downloadMB: Double = 0.0

    fun start() {
        if (isRunning) return
        isRunning = true
        threadPool.execute {
            try {
                serverSocket = ServerSocket(port)
                Log.i(TAG, "Web dashboard started on port $port")
                while (isRunning) {
                    val client = serverSocket?.accept() ?: break
                    threadPool.execute {
                        try { handleClient(client) }
                        catch (e: Exception) { Log.e(TAG, "Error: ${e.message}") }
                        finally { try { client.close() } catch (_: Exception) {} }
                    }
                }
            } catch (e: Exception) {
                if (isRunning) Log.e(TAG, "Server error: ${e.message}")
            }
        }
    }

    fun stop() {
        isRunning = false
        try { serverSocket?.close() } catch (_: Exception) {}
        threadPool.shutdownNow()
        Log.i(TAG, "Web dashboard stopped")
    }

    private fun handleClient(socket: java.net.Socket) {
        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
        val output = socket.getOutputStream()

        // Read and discard HTTP request
        val requestLine = reader.readLine() ?: return
        while (true) {
            val header = reader.readLine() ?: break
            if (header.isEmpty()) break
        }

        val path = requestLine.split(" ").getOrNull(1) ?: "/"

        val body: ByteArray
        val contentType: String

        when {
            path == "/api/status" -> {
                contentType = "application/json"
                body = generateStatusJson().toByteArray()
            }
            else -> {
                contentType = "text/html; charset=utf-8"
                body = generateDashboardHtml().toByteArray()
            }
        }

        val headers = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(Charsets.UTF_8))
        output.write(body)
        output.flush()
    }

    private fun generateStatusJson(): String {
        val devicesJson = connectedDevices.joinToString(",") { "\"$it\"" }
        return """{"ssid":"$ssid","password":"$password","devices":[$devicesJson],"upload_mb":$uploadMB,"download_mb":$downloadMB,"active":true}"""
    }

    private fun generateDashboardHtml(): String {
        val deviceList = if (connectedDevices.isEmpty()) {
            "<li class='empty'>No devices connected</li>"
        } else {
            connectedDevices.joinToString("\n") { "<li>📱 $it</li>" }
        }

        return """
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>UPIPOS Dashboard</title>
    <style>
        * { box-sizing: border-box; margin: 0; padding: 0; }
        body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif; background: linear-gradient(135deg, #004D40 0%, #00796B 100%); min-height: 100vh; color: #333; }
        .header { background: rgba(255,255,255,0.1); padding: 20px; text-align: center; color: white; }
        .header h1 { font-size: 28px; margin-bottom: 4px; }
        .header .sub { opacity: 0.8; font-size: 14px; }
        .container { max-width: 600px; margin: 20px auto; padding: 0 16px; }
        .card { background: white; border-radius: 16px; padding: 20px; margin-bottom: 16px; box-shadow: 0 4px 12px rgba(0,0,0,0.15); }
        .card h2 { color: #00796B; margin-bottom: 12px; font-size: 18px; }
        .stat-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
        .stat { background: #E0F2F1; border-radius: 12px; padding: 16px; text-align: center; }
        .stat .value { font-size: 24px; font-weight: bold; color: #00796B; }
        .stat .label { font-size: 12px; color: #666; margin-top: 4px; }
        .info-row { display: flex; justify-content: space-between; padding: 8px 0; border-bottom: 1px solid #eee; }
        .info-row:last-child { border-bottom: none; }
        .info-row .key { color: #666; }
        .info-row .val { font-weight: bold; font-family: monospace; }
        ul { list-style: none; }
        ul li { padding: 8px 0; border-bottom: 1px solid #f0f0f0; }
        ul li.empty { color: #999; font-style: italic; }
        .badge { display: inline-block; background: #4CAF50; color: white; padding: 4px 12px; border-radius: 20px; font-size: 12px; }
    </style>
</head>
<body>
    <div class="header">
        <h1>📡 UPIPOS Dashboard</h1>
        <div class="sub">Hotspot Control Panel</div>
    </div>
    <div class="container">
        <div class="card">
            <h2>Status <span class="badge">Active</span></h2>
            <div class="stat-grid">
                <div class="stat">
                    <div class="value">${connectedDevices.size}</div>
                    <div class="label">Connected Devices</div>
                </div>
                <div class="stat">
                    <div class="value">${"%.1f".format(uploadMB + downloadMB)}</div>
                    <div class="label">Total Data (MB)</div>
                </div>
                <div class="stat">
                    <div class="value">${"%.1f".format(uploadMB)}</div>
                    <div class="label">Upload (MB)</div>
                </div>
                <div class="stat">
                    <div class="value">${"%.1f".format(downloadMB)}</div>
                    <div class="label">Download (MB)</div>
                </div>
            </div>
        </div>

        <div class="card">
            <h2>🔑 Hotspot Info</h2>
            <div class="info-row"><span class="key">SSID</span><span class="val">$ssid</span></div>
            <div class="info-row"><span class="key">Password</span><span class="val">$password</span></div>
            <div class="info-row"><span class="key">HTTP Proxy</span><span class="val">192.168.49.1:8282</span></div>
            <div class="info-row"><span class="key">SOCKS5 Proxy</span><span class="val">192.168.49.1:8181</span></div>
            <div class="info-row"><span class="key">VPN (SSTP)</span><span class="val">192.168.49.1:8383</span></div>
        </div>

        <div class="card">
            <h2>📱 Connected Devices</h2>
            <ul>$deviceList</ul>
        </div>

        <div class="card">
            <h2>🖥️ Windows Setup</h2>
            <p style="margin-bottom: 12px;">Download and run as Administrator:</p>
            <a href="http://192.168.49.1:7777/wbt" style="display:inline-block;background:#00796B;color:white;padding:10px 20px;border-radius:8px;text-decoration:none;font-weight:bold;">Download VPN Script</a>
        </div>
    </div>
    <script>
        // Auto-refresh every 5 seconds
        setTimeout(function() { location.reload(); }, 5000);
    </script>
</body>
</html>
""".trimIndent()
    }
}

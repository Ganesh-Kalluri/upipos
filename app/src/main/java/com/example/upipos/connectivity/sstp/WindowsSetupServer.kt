package com.example.upipos.connectivity.sstp

import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.ServerSocket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Simple HTTP server that serves Windows setup resources:
 * - `/wbt` → Windows batch script for automated SSTP VPN setup
 * - `/cert` → PKCS#12 certificate for SSL trust
 * - `/` → HTML page with setup instructions
 *
 * Listens on port 7777.
 */
class WindowsSetupServer(private val port: Int = 7777) {

    companion object {
        private const val TAG = "WindowsSetupServer"
    }

    private var serverSocket: ServerSocket? = null
    private val threadPool = Executors.newCachedThreadPool()
    @Volatile private var isRunning = false

    /** Start the HTTP server. */
    fun start() {
        if (isRunning) return
        isRunning = true
        threadPool.execute {
            try {
                serverSocket = ServerSocket(port)
                Log.i(TAG, "Windows setup server started on port $port")
                while (isRunning) {
                    val client = serverSocket?.accept() ?: break
                    threadPool.execute {
                        try {
                            handleClient(client)
                        } catch (e: Exception) {
                            Log.e(TAG, "Client handling error: ${e.message}")
                        } finally {
                            try { client.close() } catch (_: Exception) {}
                        }
                    }
                }
            } catch (e: Exception) {
                if (isRunning) Log.e(TAG, "Server error: ${e.message}")
            }
        }
    }

    /** Stop the server. */
    fun stop() {
        isRunning = false
        try { serverSocket?.close() } catch (_: Exception) {}
        threadPool.shutdownNow()
        Log.i(TAG, "Windows setup server stopped")
    }

    private fun handleClient(socket: java.net.Socket) {
        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
        val output = socket.getOutputStream()

        // Read request line
        val requestLine = reader.readLine() ?: return
        // Read and discard headers
        while (true) {
            val header = reader.readLine() ?: break
            if (header.isEmpty()) break
        }

        val path = requestLine.split(" ").getOrNull(1) ?: "/"

        when {
            path.startsWith("/wbt") -> {
                val script = generateBatchScript()
                sendResponse(output, "application/octet-stream", script.toByteArray(),
                    "Content-Disposition: attachment; filename=\"upipos_vpn_setup.bat\"")
            }
            path.startsWith("/cert") -> {
                val certInfo = "Certificate download not yet configured."
                sendResponse(output, "text/plain", certInfo.toByteArray())
            }
            else -> {
                val html = generateSetupPage()
                sendResponse(output, "text/html; charset=utf-8", html.toByteArray())
            }
        }
    }

    private fun sendResponse(output: java.io.OutputStream, contentType: String, body: ByteArray, extraHeader: String? = null) {
        val headers = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Connection: close\r\n")
            if (extraHeader != null) append("$extraHeader\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(Charsets.UTF_8))
        output.write(body)
        output.flush()
    }

    /** Generate the Windows batch script for automated SSTP VPN setup. */
    private fun generateBatchScript(): String = """
@echo off
echo ===================================
echo  UPIPOS VPN Setup for Windows
echo ===================================
echo.
echo Setting up SSTP VPN connection...
echo.

REM Add VPN connection
powershell -Command "Add-VpnConnection -Name 'UPIPOS VPN' -ServerAddress '192.168.49.1' -TunnelType Sstp -AuthenticationMethod MSChapv2 -EncryptionLevel Optional -RememberCredential -SplitTunneling ${'$'}false -Force"

REM Set credentials (default: admin/admin)
powershell -Command "${'$'}vpn = Get-VpnConnection -Name 'UPIPOS VPN'; rasdial 'UPIPOS VPN' admin admin"

echo.
echo VPN connection established!
echo If prompted for certificate trust, click 'Yes'.
echo.
pause
""".trimIndent()

    /** Generate the HTML setup instructions page. */
    private fun generateSetupPage(): String = """
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>UPIPOS - Connection Setup</title>
    <style>
        * { box-sizing: border-box; margin: 0; padding: 0; }
        body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif; background: #f5f5f5; color: #333; line-height: 1.6; }
        .container { max-width: 600px; margin: 20px auto; padding: 20px; }
        .card { background: white; border-radius: 12px; padding: 24px; margin-bottom: 16px; box-shadow: 0 2px 8px rgba(0,0,0,0.1); }
        h1 { color: #00796B; font-size: 24px; margin-bottom: 8px; }
        h2 { color: #004D40; font-size: 18px; margin-bottom: 12px; }
        .badge { display: inline-block; background: #00796B; color: white; padding: 4px 12px; border-radius: 20px; font-size: 12px; }
        .step { margin: 8px 0; padding-left: 20px; }
        .step::before { content: "→"; margin-left: -20px; margin-right: 8px; color: #00796B; }
        a.btn { display: inline-block; background: #00796B; color: white; padding: 12px 24px; border-radius: 8px; text-decoration: none; font-weight: bold; margin: 8px 4px; }
        a.btn:hover { background: #004D40; }
        code { background: #e8e8e8; padding: 2px 8px; border-radius: 4px; font-family: monospace; }
        .info { background: #E0F2F1; padding: 12px; border-radius: 8px; border-left: 4px solid #00796B; margin-top: 12px; }
    </style>
</head>
<body>
    <div class="container">
        <div class="card">
            <h1>UPIPOS Hotspot</h1>
            <span class="badge">Connected ✓</span>
            <p style="margin-top: 12px;">You are connected to the UPIPOS hotspot. Follow the instructions below to set up internet access.</p>
        </div>
        
        <div class="card">
            <h2>🖥️ Windows Setup (Automatic)</h2>
            <p class="step">Download and run the setup script as Administrator</p>
            <a href="/wbt" class="btn">Download Setup Script</a>
            <div class="info">The script creates an SSTP VPN connection that routes your internet through this phone.</div>
        </div>

        <div class="card">
            <h2>🔧 Manual Proxy Setup</h2>
            <p>If VPN doesn't work, configure your browser/system proxy:</p>
            <p class="step">HTTP Proxy: <code>192.168.49.1:8282</code></p>
            <p class="step">SOCKS5 Proxy: <code>192.168.49.1:8181</code></p>
        </div>

        <div class="card">
            <h2>📱 Android Setup</h2>
            <p class="step">Install UPIPOS app on your device</p>
            <p class="step">Open Connectivity → VPN Client → Connect</p>
            <div class="info">The VPN routes all traffic automatically — no proxy config needed.</div>
        </div>
    </div>
</body>
</html>
""".trimIndent()
}

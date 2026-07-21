package com.example.upipos.connectivity

import android.content.Context
import android.util.Log
import com.example.upipos.qr.QrCodeGenerator
import com.example.upipos.security.SecurityHelper
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Local web server listening on port 5555.
 * Hosts the merchant UPI POS payment terminal UI for connected customers to view
 * and scan the active payment QR code.
 */
class TerminalWebServer(private val context: Context, private val port: Int = 5555) {

    companion object {
        private const val TAG = "TerminalWebServer"
    }

    private var serverSocket: ServerSocket? = null
    private val threadPool = Executors.newCachedThreadPool()
    @Volatile private var isRunning = false

    fun start() {
        if (isRunning) return
        isRunning = true
        threadPool.execute {
            try {
                serverSocket = ServerSocket(port)
                Log.i(TAG, "Terminal web server started on port $port")
                while (isRunning) {
                    val client = serverSocket?.accept() ?: break
                    threadPool.execute {
                        try {
                            handleClient(client)
                        } catch (e: Exception) {
                            Log.e(TAG, "Error handling client: ${e.message}")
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

    fun stop() {
        isRunning = false
        try { serverSocket?.close() } catch (_: Exception) {}
        threadPool.shutdownNow()
        Log.i(TAG, "Terminal web server stopped")
    }

    private fun handleClient(socket: Socket) {
        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
        val output = socket.getOutputStream()

        val requestLine = reader.readLine() ?: return
        while (true) {
            val header = reader.readLine() ?: break
            if (header.isEmpty()) break
        }

        val path = requestLine.split(" ").getOrNull(1) ?: "/"

        when {
            path.startsWith("/api/status") -> {
                val json = getStatusJson()
                sendResponse(output, "application/json", json.toByteArray())
            }
            path.startsWith("/qr") -> {
                val upiUrl = getUpiUrl()
                val qrBytes = if (upiUrl.isNotEmpty()) {
                    val bitmap = QrCodeGenerator.generateQrCode(upiUrl, 400)
                    if (bitmap != null) {
                        val baos = ByteArrayOutputStream()
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, baos)
                        baos.toByteArray()
                    } else {
                        ByteArray(0)
                    }
                } else {
                    ByteArray(0)
                }
                sendResponse(output, "image/png", qrBytes)
            }
            else -> {
                val html = getHtmlPage()
                sendResponse(output, "text/html; charset=utf-8", html.toByteArray())
            }
        }
    }

    private fun sendResponse(output: java.io.OutputStream, contentType: String, body: ByteArray) {
        val headers = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(Charsets.UTF_8))
        output.write(body)
        output.flush()
    }

    private fun getStatusJson(): String {
        val sharedPrefs = context.getSharedPreferences("UpiPosPrefs", Context.MODE_PRIVATE)
        val encryptedUpi = sharedPrefs.getString("upi_id_enc", "") ?: ""
        val upiId = if (encryptedUpi.isNotEmpty()) {
            try { SecurityHelper.decrypt(encryptedUpi) } catch (_: Exception) { "" }
        } else ""

        val hotspotPrefs = context.getSharedPreferences("UpiPosHotspotPrefs", Context.MODE_PRIVATE)
        val isDynamic = hotspotPrefs.getBoolean("current_mode_dynamic", false)
        val amount = hotspotPrefs.getString("current_amount", "") ?: ""

        return """{"upi_id":"$upiId","is_dynamic":$isDynamic,"amount":"$amount"}"""
    }

    private fun getUpiUrl(): String {
        val sharedPrefs = context.getSharedPreferences("UpiPosPrefs", Context.MODE_PRIVATE)
        val encryptedUpi = sharedPrefs.getString("upi_id_enc", "") ?: ""
        val upiId = if (encryptedUpi.isNotEmpty()) {
            try { SecurityHelper.decrypt(encryptedUpi) } catch (_: Exception) { return "" }
        } else return ""

        val hotspotPrefs = context.getSharedPreferences("UpiPosHotspotPrefs", Context.MODE_PRIVATE)
        val isDynamic = hotspotPrefs.getBoolean("current_mode_dynamic", false)
        val amount = hotspotPrefs.getString("current_amount", "") ?: ""

        return if (isDynamic && amount.trim().isNotEmpty()) {
            "upi://pay?pa=$upiId&am=${amount.trim()}&cu=INR"
        } else {
            "upi://pay?pa=$upiId&cu=INR"
        }
    }

    private fun getHtmlPage(): String {
        return """
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>UPI POS Terminal</title>
    <style>
        * { box-sizing: border-box; margin: 0; padding: 0; }
        body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; background-color: #f5f5f5; color: #333; display: flex; flex-direction: column; min-height: 100vh; }
        .container { flex: 1; display: flex; flex-direction: column; align-items: center; justify-content: center; padding: 16px; }
        .mode-row { display: flex; justify-content: center; margin-bottom: 24px; gap: 12px; }
        .badge { background-color: #e0f2f1; color: #00796B; padding: 6px 16px; border-radius: 20px; font-size: 14px; font-weight: bold; border: 1px solid #b2dfdb; }
        .badge.active { background-color: #00796B; color: white; }
        .card { background: white; border-radius: 16px; padding: 32px; box-shadow: 0 4px 12px rgba(0,0,0,0.1); width: 100%; max-width: 360px; display: flex; flex-direction: column; align-items: center; }
        .qr-container { width: 240px; height: 240px; background-color: #fff; padding: 8px; border: 1px solid #e0e0e0; border-radius: 8px; display: flex; align-items: center; justify-content: center; margin-bottom: 24px; position: relative; }
        .qr-image { width: 100%; height: 100%; object-fit: contain; }
        .amount-text { font-size: 32px; font-weight: bold; color: #00796B; margin-bottom: 8px; text-align: center; }
        .merchant-text { font-size: 12px; color: #666; text-align: center; word-break: break-all; }
        .empty-text { font-size: 14px; color: #999; text-align: center; padding: 20px; }
    </style>
</head>
<body>
    <div class="container">
        <div id="setup-warning" style="display: none; text-align: center; padding: 20px;">
            <h3 style="color: #c62828;">Merchant UPI ID Not Configured</h3>
            <p style="color: #666; margin-top: 8px;">Please wait for the merchant to configure their UPI ID in Settings.</p>
        </div>
        <div id="terminal-content">
            <div class="mode-row">
                <span id="static-badge" class="badge">Static UPI QR</span>
                <span id="dynamic-badge" class="badge">Dynamic UPI QR</span>
            </div>
            <div class="card">
                <div class="qr-container">
                    <img id="qr-img" class="qr-image" src="/qr" alt="UPI Payment QR Code">
                </div>
                <div id="amount" class="amount-text">PAY ANY AMOUNT</div>
                <div id="merchant" class="merchant-text">Merchant ID: -</div>
            </div>
        </div>
    </div>
    <script>
        var lastUpiId = "";
        var lastIsDynamic = false;
        var lastAmount = "";

        function checkStatus() {
            fetch('/api/status')
                .then(response => response.json())
                .then(data => {
                    if (!data.upi_id) {
                        document.getElementById('setup-warning').style.display = 'block';
                        document.getElementById('terminal-content').style.display = 'none';
                        return;
                    }
                    document.getElementById('setup-warning').style.display = 'none';
                    document.getElementById('terminal-content').style.display = 'block';

                    if (data.upi_id !== lastUpiId || data.is_dynamic !== lastIsDynamic || data.amount !== lastAmount) {
                        lastUpiId = data.upi_id;
                        lastIsDynamic = data.is_dynamic;
                        lastAmount = data.amount;

                        document.getElementById('qr-img').src = '/qr?t=' + new Date().getTime();

                        if (data.is_dynamic) {
                            document.getElementById('static-badge').className = 'badge';
                            document.getElementById('dynamic-badge').className = 'badge active';
                            if (data.amount) {
                                document.getElementById('amount').innerText = '₹ ' + data.amount;
                            } else {
                                document.getElementById('amount').innerText = 'Enter Amount on Phone';
                            }
                        } else {
                            document.getElementById('static-badge').className = 'badge active';
                            document.getElementById('dynamic-badge').className = 'badge';
                            document.getElementById('amount').innerText = 'PAY ANY AMOUNT';
                        }

                        document.getElementById('merchant').innerText = 'Merchant ID: ' + data.upi_id;
                    }
                })
                .catch(err => console.error("Error fetching status:", err));
        }

        setInterval(checkStatus, 1000);
        checkStatus();
    </script>
</body>
</html>
""".trimIndent()
    }
}

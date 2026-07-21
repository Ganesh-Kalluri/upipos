package com.example.upipos.connectivity

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class WhatsAppGatewayManager private constructor(private val context: Context) {

    companion object {
        @Volatile
        private var INSTANCE: WhatsAppGatewayManager? = null

        fun getInstance(context: Context): WhatsAppGatewayManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: WhatsAppGatewayManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    var gatewayUrl by mutableStateOf("http://127.0.0.1:4445")
    var isConnected by mutableStateOf(false)
    var statusText by mutableStateOf("Starting Node.js Engine...")
    var qrCodeContent by mutableStateOf<String?>(null)
    var lastSentMessage by mutableStateOf<String?>(null)
    var userJid by mutableStateOf<String?>(null)
    var diagnosticInfo by mutableStateOf<String?>(null)

    val formattedUserPhone: String?
        get() {
            val jid = userJid
            if (jid.isNullOrBlank()) return null
            val rawDigits = jid.substringBefore("@").substringBefore(":")
            val cleanDigits = rawDigits.filter { it.isDigit() }
            return when {
                cleanDigits.length == 12 && cleanDigits.startsWith("91") -> {
                    "+91 ${cleanDigits.substring(2, 7)} ${cleanDigits.substring(7)}"
                }
                cleanDigits.length == 10 -> {
                    "+91 ${cleanDigits.substring(0, 5)} ${cleanDigits.substring(5)}"
                }
                cleanDigits.length > 5 -> {
                    "+$cleanDigits"
                }
                else -> jid
            }
        }

    private var pollingJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val nodeManager by lazy { NodeServerManager.getInstance(context) }
    private var pollCount = 0

    fun updateGatewayUrl(newUrl: String) {
        var cleanUrl = newUrl.trim()
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            cleanUrl = "http://$cleanUrl"
        }
        if (!cleanUrl.substringAfter("://").contains(":")) {
            cleanUrl = "$cleanUrl:4445"
        }
        gatewayUrl = cleanUrl
    }

    fun startGateway() {
        // Start Node.js in separate process
        nodeManager.startEmbeddedNodeServer()

        if (pollingJob?.isActive == true) return
        statusText = "Starting Node.js Engine..."
        pollCount = 0

        pollingJob = scope.launch {
            delay(1500)

            while (isActive) {
                pollCount++
                try {
                    val activeTarget = findActiveEndpoint()
                    if (activeTarget != null) {
                        diagnosticInfo = "Connected to $activeTarget"
                        fetchStatusAndQr(activeTarget)
                    } else {
                        val consoleLog = readNodeConsoleLog()
                        if (consoleLog.isNotBlank()) {
                            statusText = "Node.js Log Output Available"
                            diagnosticInfo = "Log:\n$consoleLog"
                        } else {
                            statusText = "Waiting for Node.js HTTP server..."
                            diagnosticInfo = "Poll #$pollCount - No response from $gatewayUrl yet"
                        }
                        isConnected = false
                    }
                } catch (e: Exception) {
                    val consoleLog = readNodeConsoleLog()
                    if (consoleLog.isNotBlank()) {
                        diagnosticInfo = "Log:\n$consoleLog"
                    } else {
                        diagnosticInfo = "Poll #$pollCount - ${e.localizedMessage}"
                    }
                    statusText = "Connecting..."
                    isConnected = false
                }
                delay(2000)
            }
        }
    }

    private fun readNodeConsoleLog(): String {
        return try {
            val logFile = File(context.filesDir, "whatsapp/node_console.log")
            if (logFile.exists() && logFile.length() > 0) {
                val lines = logFile.readLines()
                lines.takeLast(16).joinToString("\n")
            } else {
                ""
            }
        } catch (e: Exception) {
            "Error reading log: ${e.message}"
        }
    }

    fun stopGateway() {
        pollingJob?.cancel()
        pollingJob = null
        statusText = "Gateway Stopped"
        qrCodeContent = null
        isConnected = false
    }

    fun logoutAndResetSession() {
        scope.launch {
            try {
                statusText = "Resetting Session & Clearing Keys..."
                isConnected = false
                qrCodeContent = null
                userJid = null

                val activeTarget = findActiveEndpoint() ?: gatewayUrl
                val url = URL("$activeTarget/logout")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                conn.responseCode
                conn.disconnect()

                // Wipe session credential directories on disk to force fresh QR pairing
                val waSessionDir = File(context.filesDir, "whatsapp/.local-session")
                if (waSessionDir.exists()) waSessionDir.deleteRecursively()
                
                val rootSessionDir = File(context.filesDir, ".local-session")
                if (rootSessionDir.exists()) rootSessionDir.deleteRecursively()

                statusText = "Logged out. Generating fresh QR code..."
                delay(1200)
                fetchStatusAndQr(activeTarget)
            } catch (e: Exception) {
                statusText = "Logout Error: ${e.localizedMessage}"
            }
        }
    }

    private fun findActiveEndpoint(): String? {
        val targets = listOf(gatewayUrl, "http://127.0.0.1:4445", "http://192.168.49.1:4445")
        for (target in targets.distinct()) {
            try {
                val url = URL("$target/status")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.connectTimeout = 1000
                conn.readTimeout = 1000
                val code = conn.responseCode
                conn.disconnect()
                if (code == 200) {
                    return target
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private fun fetchStatusAndQr(baseUrl: String) {
        val statusUrl = URL("$baseUrl/status")
        val statusConn = statusUrl.openConnection() as HttpURLConnection
        statusConn.requestMethod = "GET"
        statusConn.connectTimeout = 2000
        statusConn.readTimeout = 2000

        if (statusConn.responseCode == 200) {
            val reader = BufferedReader(InputStreamReader(statusConn.inputStream))
            val response = reader.readText()
            reader.close()
            val json = JSONObject(response)

            isConnected = json.optBoolean("connected", false)
            userJid = json.optString("userJid", "")
            val rawStatus = json.optString("status", "Unknown")

            statusText = if (isConnected) {
                if (userJid?.isNotEmpty() == true) "Connected as $userJid" else rawStatus
            } else {
                "Scan QR Code to Pair"
            }

            if (!isConnected) {
                fetchQrCode(baseUrl)
            } else {
                qrCodeContent = null
            }
        }
        statusConn.disconnect()
    }

    private fun fetchQrCode(baseUrl: String) {
        val qrUrl = URL("$baseUrl/qr")
        val qrConn = qrUrl.openConnection() as HttpURLConnection
        qrConn.requestMethod = "GET"
        qrConn.connectTimeout = 2000
        qrConn.readTimeout = 2000

        if (qrConn.responseCode == 200) {
            val reader = BufferedReader(InputStreamReader(qrConn.inputStream))
            val response = reader.readText()
            reader.close()
            val json = JSONObject(response)
            val rawQr = json.optString("qr", "")
            if (rawQr.isNotEmpty() && rawQr != "null") {
                qrCodeContent = rawQr
            }
        }
        qrConn.disconnect()
    }

    fun sendTestMessage(recipient: String, text: String): Boolean {
        if (recipient.isBlank() || text.isBlank()) return false
        scope.launch {
            try {
                val url = URL("$gatewayUrl/send")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true

                val body = JSONObject().apply {
                    put("to", recipient)
                    put("text", text)
                }.toString()

                conn.outputStream.use { os ->
                    os.write(body.toByteArray(Charsets.UTF_8))
                }

                if (conn.responseCode == 200) {
                    lastSentMessage = "Sent to $recipient: $text"
                } else {
                    lastSentMessage = "Failed: HTTP ${conn.responseCode}"
                }
                conn.disconnect()
            } catch (e: Exception) {
                lastSentMessage = "Error: ${e.localizedMessage}"
            }
        }
        return true
    }
}

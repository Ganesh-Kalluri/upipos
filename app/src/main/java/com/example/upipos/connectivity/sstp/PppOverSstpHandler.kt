package com.example.upipos.connectivity.sstp

import android.util.Log
import com.example.upipos.connectivity.nio.NioRouter
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket

/**
 * PPP-over-SSTP handler for a single SSTP client connection.
 *
 * Performs the complete SSTP handshake (HTTP CONNECT → SSTP control exchange),
 * then processes PPP frames for link negotiation (LCP, PAP, CHAP, IPCP) and
 * IPv4 data forwarding through a dedicated [NioRouter] in PPP mode.
 *
 * ## SSTP Protocol Flow
 * 1. Client sends HTTP CONNECT request
 * 2. Server responds with HTTP 200 OK
 * 3. Server sends SSTP Call Connect Request
 * 4. Client sends Call Connect ACK → server replies with binding info + nonce
 * 5. PPP frames are exchanged inside SSTP data messages
 *
 * ## PPP Protocols Handled
 * - `0xC021` — LCP (Link Control Protocol): negotiation echo
 * - `0xC023` — PAP (Password Authentication Protocol): always accept
 * - `0xC223` — CHAP (Challenge Handshake Authentication Protocol): always accept
 * - `0x8021` — IPCP (IP Control Protocol): assigns `192.168.49.X` from pool
 * - `0x0021` — IPv4 data: routed through [NioRouter]
 *
 * Ported from NetShare's `d2/j.java`.
 *
 * @param sslSocket The accepted SSL socket from [SstpVpnServer].
 * @param onFinished Callback invoked when this handler terminates.
 */
class PppOverSstpHandler(
    private val sslSocket: SSLSocket,
    private val onFinished: ((PppOverSstpHandler) -> Unit)? = null
) : Runnable {

    companion object {
        private const val TAG = "PppSstpHandler"

        // --- SSTP Constants ---

        /** Maximum SSTP message size (header + payload). */
        private const val MAX_SSTP_MSG_SIZE = 4096

        /** SSTP version/message type byte: data message. */
        private const val SSTP_DATA_MSG: Int = 0x10

        /** SSTP version/message type byte: control message. */
        private const val SSTP_CTRL_MSG: Int = 0x10

        // SSTP Control Message Types (byte offset 1)
        private const val SSTP_MSG_CALL_CONNECT_REQUEST: Int = 0x01
        private const val SSTP_MSG_CALL_CONNECT_ACK: Int = 0x01
        private const val SSTP_MSG_CALL_CONNECT_NAK: Int = 0x02
        private const val SSTP_MSG_CALL_ABORT: Int = 0x05
        private const val SSTP_MSG_CALL_DISCONNECT: Int = 0x06
        private const val SSTP_MSG_CALL_DISCONNECT_ACK: Int = 0x07
        private const val SSTP_MSG_ECHO_REQUEST: Int = 0x08
        private const val SSTP_MSG_ECHO_RESPONSE: Int = 0x09

        // --- PPP Protocol IDs ---

        private const val PPP_LCP: Int = 0xC021
        private const val PPP_PAP: Int = 0xC023
        private const val PPP_CHAP: Int = 0xC223
        private const val PPP_IPCP: Int = 0x8021
        private const val PPP_IPV4: Int = 0x0021

        // --- PPP LCP/IPCP Codes ---

        private const val PPP_CONFIGURE_REQUEST: Int = 0x01
        private const val PPP_CONFIGURE_ACK: Int = 0x02
        private const val PPP_CONFIGURE_NAK: Int = 0x03
        private const val PPP_CONFIGURE_REJECT: Int = 0x04
        private const val PPP_ECHO_REQUEST: Int = 0x09
        private const val PPP_ECHO_REPLY: Int = 0x0A

        // --- IPCP Option Types ---

        private const val IPCP_OPTION_IP_ADDRESS: Int = 0x03

        // --- IP Pool ---

        /** Base IP for the PPP client address pool: 192.168.49.0/24. */
        private const val IP_POOL_BASE: Int = -1062716160  // 0xC0A83100 = 192.168.49.0

        /** Server gateway IP: 192.168.49.1 */
        private const val SERVER_IP: Int = -1062716159     // 0xC0A83101 = 192.168.49.1

        /** Atomic counter for assigning unique client IPs within the pool. */
        private val ipCounter = AtomicInteger(2) // start at .2

        // --- HTTP Response ---

        private const val HTTP_200_RESPONSE =
            "HTTP/1.1 200\r\n" +
            "Content-Length: 18446744073709551615\r\n" +
            "Server: Microsoft-HTTPAPI/2.0\r\n"
    }

    // --- Instance State ---

    private val running = AtomicBoolean(true)
    private lateinit var inputStream: InputStream
    private lateinit var outputStream: OutputStream
    private val writeLock = Any()

    /** Dedicated NIO router for this SSTP session (PPP mode). */
    private var nioRouter: NioRouter? = null

    /** The IP address assigned to this PPP client. */
    private var assignedClientIp: Int = 0

    /** 32-byte nonce used for SSTP binding. */
    private val bindingNonce = ByteArray(32)

    // ──────────────────────────────────────────────
    //  Public API
    // ──────────────────────────────────────────────

    /**
     * Shuts down this handler, closing the SSL socket and NIO router.
     */
    fun shutdown() {
        if (!running.getAndSet(false)) return
        Log.d(TAG, "Shutting down handler for ${sslSocket.remoteSocketAddress}")
        cleanup()
    }

    // ──────────────────────────────────────────────
    //  Main Run Loop
    // ──────────────────────────────────────────────

    override fun run() {
        try {
            inputStream = sslSocket.inputStream
            outputStream = sslSocket.outputStream

            // Assign a unique client IP from the pool
            val ipIndex = ipCounter.getAndIncrement() and 0xFF
            assignedClientIp = IP_POOL_BASE or (if (ipIndex == 0) 2 else ipIndex)

            Log.i(TAG, "SSTP session started from ${sslSocket.remoteSocketAddress}, " +
                    "assigned IP ${ipToString(assignedClientIp)}")

            // Step 1: SSTP HTTP handshake
            if (!performHttpHandshake()) {
                Log.w(TAG, "HTTP handshake failed")
                return
            }

            // Step 2: Send SSTP Call Connect Request
            sendCallConnectRequest()

            // Step 3: Start NIO router in PPP mode
            startNioRouter()

            // Step 4: Enter main processing loop
            processMessages()

        } catch (e: IOException) {
            if (running.get()) {
                Log.e(TAG, "I/O error in SSTP handler: ${e.message}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error in SSTP handler", e)
        } finally {
            cleanup()
            onFinished?.invoke(this)
            Log.i(TAG, "SSTP session ended for IP ${ipToString(assignedClientIp)}")
        }
    }

    // ──────────────────────────────────────────────
    //  SSTP HTTP Handshake
    // ──────────────────────────────────────────────

    /**
     * Reads the client's HTTP CONNECT request and sends the HTTP 200 response.
     *
     * The SSTP protocol tunnels PPP inside HTTPS. The initial exchange is a
     * standard HTTP CONNECT request/response before switching to SSTP framing.
     *
     * @return `true` if the handshake completed successfully.
     */
    private fun performHttpHandshake(): Boolean {
        // Read HTTP request line-by-line until empty line
        val requestBuilder = StringBuilder()
        var prevByte = -1
        var lineBreakCount = 0

        while (running.get()) {
            val b = inputStream.read()
            if (b == -1) return false

            requestBuilder.append(b.toChar())

            if (b == '\n'.code) {
                if (prevByte == '\r'.code || prevByte == '\n'.code) {
                    lineBreakCount++
                } else {
                    lineBreakCount = 0
                }
                // Detect end of HTTP headers (blank line: \r\n\r\n or \n\n)
                if (lineBreakCount >= 1 && requestBuilder.endsWith("\r\n\r\n")) {
                    break
                }
                if (lineBreakCount >= 1 && requestBuilder.endsWith("\n\n")) {
                    break
                }
            }
            prevByte = b
        }

        val request = requestBuilder.toString()
        if (!request.contains("SSTP_DUPLEX_POST", ignoreCase = true) &&
            !request.contains("CONNECT", ignoreCase = true)) {
            Log.w(TAG, "Unexpected HTTP request: ${request.take(100)}")
            // Accept anyway for compatibility — some clients use GET
        }

        Log.d(TAG, "Received SSTP HTTP request:\n${request.take(200)}")

        // Send HTTP 200 OK response
        val dateFormat = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
        dateFormat.timeZone = TimeZone.getTimeZone("GMT")
        val dateHeader = "Date: ${dateFormat.format(Date())}\r\n"

        val response = HTTP_200_RESPONSE + dateHeader + "\r\n"
        synchronizedWrite(response.toByteArray(Charsets.US_ASCII))
        Log.d(TAG, "Sent HTTP 200 OK response")

        return true
    }

    // ──────────────────────────────────────────────
    //  SSTP Call Connect
    // ──────────────────────────────────────────────

    /**
     * Sends the SSTP Call Connect Request message to the client.
     *
     * Format: [0x10, 0x01, 0x00, 0x0E] followed by 10 bytes of nonce data.
     */
    private fun sendCallConnectRequest() {
        // SSTP header: version 0x10, type=CallConnectRequest(0x01),
        // length=0x000E (14 bytes total)
        val msg = ByteArray(14)
        msg[0] = 0x10.toByte()                // Version
        msg[1] = 0x01.toByte()                // Message type: Call Connect Request
        msg[2] = 0x00.toByte()                // Length high byte
        msg[3] = 0x0E.toByte()                // Length low byte (14)
        // Remaining 10 bytes: protocol/nonce data (zeroed is valid)
        SecureRandom().nextBytes(msg.copyOfRange(4, 14).also {
            System.arraycopy(it, 0, msg, 4, 10)
        })

        synchronizedWrite(msg)
        Log.d(TAG, "Sent SSTP Call Connect Request")
    }

    // ──────────────────────────────────────────────
    //  NIO Router Setup
    // ──────────────────────────────────────────────

    /**
     * Creates and starts a dedicated [NioRouter] in PPP mode for this session.
     *
     * The router's [NioRouter.PacketWriter] callback writes response IP packets
     * back to the SSTP client as PPP-framed data messages over the SSL socket.
     */
    private fun startNioRouter() {
        val writer = NioRouter.PacketWriter { buffer ->
            try {
                val packetData = ByteArray(buffer.remaining())
                buffer.get(packetData)
                sendPppDataFrame(PPP_IPV4, packetData)
                packetData.size
            } catch (e: IOException) {
                Log.e(TAG, "PacketWriter error: ${e.message}")
                -1
            }
        }

        val router = NioRouter(writer, NioRouter.RouterMode.PPP)
        router.start()
        nioRouter = router
        Log.d(TAG, "NIO router started in PPP mode")
    }

    // ──────────────────────────────────────────────
    //  Main Message Processing Loop
    // ──────────────────────────────────────────────

    /**
     * Reads and processes SSTP messages from the SSL socket.
     *
     * SSTP messages begin with a 4-byte header:
     * - Byte 0: Version/flags (0x10 = SSTPv1)
     * - Byte 1: Message type (control) or 0x00 (data)
     * - Bytes 2-3: Total message length (big-endian)
     *
     * Control messages (bit 0 of byte 0 set alongside 0x10 → 0x11) are
     * dispatched to [handleControlMessage]. Data messages are unwrapped
     * and their PPP payloads are forwarded to [handlePppFrame].
     */
    private fun processMessages() {
        val headerBuf = ByteArray(4)

        while (running.get()) {
            // Read 4-byte SSTP header
            if (!readFully(headerBuf, 0, 4)) {
                Log.d(TAG, "Connection closed while reading SSTP header")
                break
            }

            val versionFlags = headerBuf[0].toInt() and 0xFF
            val isControl = (versionFlags and 0x01) != 0
            val length = ((headerBuf[2].toInt() and 0xFF) shl 8) or
                    (headerBuf[3].toInt() and 0xFF)

            if (length < 4 || length > MAX_SSTP_MSG_SIZE) {
                Log.w(TAG, "Invalid SSTP message length: $length")
                break
            }

            val payloadLen = length - 4
            if (payloadLen == 0) continue

            val payload = ByteArray(payloadLen)
            if (!readFully(payload, 0, payloadLen)) {
                Log.d(TAG, "Connection closed while reading SSTP payload")
                break
            }

            try {
                if (isControl) {
                    handleControlMessage(payload)
                } else {
                    handleDataMessage(payload)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error processing SSTP message: ${e.message}")
            }
        }
    }

    // ──────────────────────────────────────────────
    //  SSTP Control Messages
    // ──────────────────────────────────────────────

    /**
     * Handles an SSTP control message based on its type field.
     *
     * @param payload The control message payload (after the 4-byte SSTP header).
     */
    private fun handleControlMessage(payload: ByteArray) {
        if (payload.size < 2) return

        val messageType = payload[0].toInt() and 0xFF

        Log.d(TAG, "SSTP control message type=$messageType, len=${payload.size}")

        when (messageType) {
            SSTP_MSG_CALL_CONNECT_ACK -> {
                // Client acknowledged our Call Connect Request
                // Send binding info with 32-byte random nonce
                sendBindingInfo()
            }

            SSTP_MSG_CALL_DISCONNECT -> {
                // Client requested disconnect
                Log.i(TAG, "Received SSTP disconnect request")
                sendDisconnectAck()
                running.set(false)
            }

            SSTP_MSG_ECHO_REQUEST -> {
                // Echo keepalive
                sendEchoReply()
            }

            SSTP_MSG_CALL_ABORT -> {
                Log.w(TAG, "Received SSTP call abort")
                running.set(false)
            }

            else -> {
                Log.d(TAG, "Unhandled SSTP control type: $messageType")
            }
        }
    }

    /**
     * Sends SSTP binding info containing a 32-byte random nonce.
     *
     * This is sent in response to a Call Connect ACK from the client,
     * completing the SSTP handshake and transitioning to PPP data exchange.
     */
    private fun sendBindingInfo() {
        SecureRandom().nextBytes(bindingNonce)

        // Control message: version 0x11 (control flag set), type, length
        val msgLen = 4 + 4 + bindingNonce.size  // header + type/attrs + nonce
        val msg = ByteArray(msgLen)
        msg[0] = 0x11.toByte()                  // Version + control flag
        msg[1] = 0x04.toByte()                  // Message type: Call Connected
        msg[2] = ((msgLen shr 8) and 0xFF).toByte()
        msg[3] = (msgLen and 0xFF).toByte()
        // Attribute header (4 bytes)
        msg[4] = 0x00.toByte()
        msg[5] = 0x03.toByte()                  // Crypto binding attribute
        msg[6] = ((bindingNonce.size + 4) shr 8).toByte()
        msg[7] = ((bindingNonce.size + 4) and 0xFF).toByte()
        // Nonce
        System.arraycopy(bindingNonce, 0, msg, 8, bindingNonce.size)

        synchronizedWrite(msg)
        Log.d(TAG, "Sent SSTP binding info with nonce")
    }

    /**
     * Sends an SSTP Disconnect ACK in response to a client disconnect request.
     */
    private fun sendDisconnectAck() {
        val msg = ByteArray(4)
        msg[0] = 0x11.toByte()                  // Version + control flag
        msg[1] = SSTP_MSG_CALL_DISCONNECT_ACK.toByte()
        msg[2] = 0x00.toByte()
        msg[3] = 0x04.toByte()                  // Length = 4 (header only)

        synchronizedWrite(msg)
        Log.d(TAG, "Sent SSTP disconnect ACK")
    }

    /**
     * Sends an SSTP Echo Reply in response to an Echo Request (keepalive).
     */
    private fun sendEchoReply() {
        val msg = ByteArray(4)
        msg[0] = 0x11.toByte()                  // Version + control flag
        msg[1] = SSTP_MSG_ECHO_RESPONSE.toByte()
        msg[2] = 0x00.toByte()
        msg[3] = 0x04.toByte()                  // Length = 4

        synchronizedWrite(msg)
        Log.d(TAG, "Sent SSTP echo reply")
    }

    // ──────────────────────────────────────────────
    //  SSTP Data Messages → PPP Frames
    // ──────────────────────────────────────────────

    /**
     * Handles an SSTP data message by extracting and processing the PPP frame.
     *
     * SSTP data messages carry PPP frames. The PPP frame starts with a 2-byte
     * protocol field identifying the payload type.
     *
     * @param payload The data message payload (PPP frame bytes).
     */
    private fun handleDataMessage(payload: ByteArray) {
        if (payload.size < 2) return

        // Extract PPP protocol field (2 bytes, big-endian)
        val protocol = ((payload[0].toInt() and 0xFF) shl 8) or
                (payload[1].toInt() and 0xFF)

        val pppPayload = if (payload.size > 2) {
            payload.copyOfRange(2, payload.size)
        } else {
            ByteArray(0)
        }

        handlePppFrame(protocol, pppPayload)
    }

    // ──────────────────────────────────────────────
    //  PPP Frame Processing
    // ──────────────────────────────────────────────

    /**
     * Dispatches a PPP frame to the appropriate protocol handler.
     *
     * @param protocol The PPP protocol ID.
     * @param data     The PPP payload (after the 2-byte protocol field).
     */
    private fun handlePppFrame(protocol: Int, data: ByteArray) {
        when (protocol) {
            PPP_LCP -> handleLcp(data)
            PPP_PAP -> handlePap(data)
            PPP_CHAP -> handleChap(data)
            PPP_IPCP -> handleIpcp(data)
            PPP_IPV4 -> handleIpv4Data(data)
            else -> Log.d(TAG, "Unknown PPP protocol: 0x${protocol.toString(16)}, len=${data.size}")
        }
    }

    // ──────────────────────────────────────────────
    //  LCP (Link Control Protocol) — 0xC021
    // ──────────────────────────────────────────────

    /**
     * Handles LCP (Link Control Protocol) messages.
     *
     * LCP is used for PPP link negotiation. This implementation echoes back
     * Configure-Request as Configure-ACK and responds to Echo-Request with
     * Echo-Reply to maintain the link.
     *
     * @param data LCP payload (code, identifier, length, options…).
     */
    private fun handleLcp(data: ByteArray) {
        if (data.size < 4) return

        val code = data[0].toInt() and 0xFF
        val identifier = data[1]
        val length = ((data[2].toInt() and 0xFF) shl 8) or (data[3].toInt() and 0xFF)

        Log.d(TAG, "LCP code=$code id=$identifier len=$length")

        when (code) {
            PPP_CONFIGURE_REQUEST -> {
                // Echo back as Configure-ACK
                val ack = data.copyOf()
                ack[0] = PPP_CONFIGURE_ACK.toByte()
                sendPppDataFrame(PPP_LCP, ack)
                Log.d(TAG, "LCP: sent Configure-ACK for id=$identifier")
            }

            PPP_ECHO_REQUEST -> {
                // Respond with Echo-Reply, preserving magic number
                val reply = data.copyOf()
                reply[0] = PPP_ECHO_REPLY.toByte()
                sendPppDataFrame(PPP_LCP, reply)
                Log.d(TAG, "LCP: sent Echo-Reply for id=$identifier")
            }

            PPP_CONFIGURE_ACK -> {
                Log.d(TAG, "LCP: received Configure-ACK")
            }

            PPP_CONFIGURE_NAK, PPP_CONFIGURE_REJECT -> {
                Log.d(TAG, "LCP: received NAK/Reject code=$code")
            }

            else -> {
                Log.d(TAG, "LCP: unhandled code=$code")
            }
        }
    }

    // ──────────────────────────────────────────────
    //  PAP (Password Authentication Protocol) — 0xC023
    // ──────────────────────────────────────────────

    /**
     * Handles PAP authentication requests.
     *
     * Always accepts the client's credentials (open authentication policy).
     * Responds with Authenticate-ACK (code 0x02).
     *
     * @param data PAP payload.
     */
    private fun handlePap(data: ByteArray) {
        if (data.size < 4) return

        val code = data[0].toInt() and 0xFF
        val identifier = data[1]

        Log.d(TAG, "PAP code=$code id=$identifier")

        if (code == 0x01) {
            // Authenticate-Request → always accept
            val successMsg = "Welcome".toByteArray(Charsets.US_ASCII)
            val ack = ByteArray(4 + 1 + successMsg.size)
            ack[0] = 0x02                          // Authenticate-ACK
            ack[1] = identifier
            val ackLen = ack.size
            ack[2] = ((ackLen shr 8) and 0xFF).toByte()
            ack[3] = (ackLen and 0xFF).toByte()
            ack[4] = successMsg.size.toByte()      // Message length
            System.arraycopy(successMsg, 0, ack, 5, successMsg.size)

            sendPppDataFrame(PPP_PAP, ack)
            Log.i(TAG, "PAP: accepted authentication for id=$identifier")
        }
    }

    // ──────────────────────────────────────────────
    //  CHAP (Challenge Handshake Auth Protocol) — 0xC223
    // ──────────────────────────────────────────────

    /**
     * Handles CHAP authentication messages.
     *
     * Always accepts the client's response (open authentication policy).
     * Responds with Success (code 0x03).
     *
     * @param data CHAP payload.
     */
    private fun handleChap(data: ByteArray) {
        if (data.size < 4) return

        val code = data[0].toInt() and 0xFF
        val identifier = data[1]

        Log.d(TAG, "CHAP code=$code id=$identifier")

        if (code == 0x02) {
            // Response → always accept with Success
            val successMsg = "S=0000000000000000000000000000000000000000"
                .toByteArray(Charsets.US_ASCII)
            val success = ByteArray(4 + successMsg.size)
            success[0] = 0x03                      // Success
            success[1] = identifier
            val successLen = success.size
            success[2] = ((successLen shr 8) and 0xFF).toByte()
            success[3] = (successLen and 0xFF).toByte()
            System.arraycopy(successMsg, 0, success, 4, successMsg.size)

            sendPppDataFrame(PPP_CHAP, success)
            Log.i(TAG, "CHAP: accepted response for id=$identifier")
        }
    }

    // ──────────────────────────────────────────────
    //  IPCP (IP Control Protocol) — 0x8021
    // ──────────────────────────────────────────────

    /**
     * Handles IPCP (IP Control Protocol) negotiation.
     *
     * Assigns the client an IP from the `192.168.49.X` pool:
     * - If the client requests `0.0.0.0` or a different IP, responds with
     *   Configure-NAK containing the assigned IP.
     * - If the client requests the assigned IP, responds with Configure-ACK.
     *
     * @param data IPCP payload.
     */
    private fun handleIpcp(data: ByteArray) {
        if (data.size < 4) return

        val code = data[0].toInt() and 0xFF
        val identifier = data[1]
        val length = ((data[2].toInt() and 0xFF) shl 8) or (data[3].toInt() and 0xFF)

        Log.d(TAG, "IPCP code=$code id=$identifier len=$length")

        if (code != PPP_CONFIGURE_REQUEST) {
            Log.d(TAG, "IPCP: non-request code=$code, ignoring")
            return
        }

        // Parse options to find IP address option (type 0x03)
        var offset = 4
        var clientRequestedIp = 0
        var ipOptionOffset = -1

        while (offset + 2 <= data.size && offset < length) {
            val optionType = data[offset].toInt() and 0xFF
            val optionLen = data[offset + 1].toInt() and 0xFF

            if (optionLen < 2) break

            if (optionType == IPCP_OPTION_IP_ADDRESS && optionLen == 6 && offset + 6 <= data.size) {
                clientRequestedIp =
                    ((data[offset + 2].toInt() and 0xFF) shl 24) or
                    ((data[offset + 3].toInt() and 0xFF) shl 16) or
                    ((data[offset + 4].toInt() and 0xFF) shl 8) or
                    (data[offset + 5].toInt() and 0xFF)
                ipOptionOffset = offset
            }

            offset += optionLen
        }

        if (clientRequestedIp == assignedClientIp) {
            // Client already has the correct IP → ACK
            val ack = data.copyOf(length.coerceAtMost(data.size))
            ack[0] = PPP_CONFIGURE_ACK.toByte()
            sendPppDataFrame(PPP_IPCP, ack)
            Log.i(TAG, "IPCP: ACK for IP ${ipToString(assignedClientIp)}")
        } else {
            // NAK with the assigned IP
            val nak = data.copyOf(length.coerceAtMost(data.size))
            nak[0] = PPP_CONFIGURE_NAK.toByte()

            if (ipOptionOffset >= 0 && ipOptionOffset + 5 < nak.size) {
                nak[ipOptionOffset + 2] = ((assignedClientIp shr 24) and 0xFF).toByte()
                nak[ipOptionOffset + 3] = ((assignedClientIp shr 16) and 0xFF).toByte()
                nak[ipOptionOffset + 4] = ((assignedClientIp shr 8) and 0xFF).toByte()
                nak[ipOptionOffset + 5] = (assignedClientIp and 0xFF).toByte()
            }

            sendPppDataFrame(PPP_IPCP, nak)
            Log.d(TAG, "IPCP: NAK, suggesting IP ${ipToString(assignedClientIp)} " +
                    "(client requested ${ipToString(clientRequestedIp)})")
        }
    }

    // ──────────────────────────────────────────────
    //  IPv4 Data — 0x0021
    // ──────────────────────────────────────────────

    /**
     * Handles an IPv4 data packet received over the PPP tunnel.
     *
     * Strips the PPP header and injects the raw IP packet into the
     * NIO router's packet queue for NAT processing and forwarding.
     *
     * @param data Raw IPv4 packet bytes (after PPP protocol field).
     */
    private fun handleIpv4Data(data: ByteArray) {
        val router = nioRouter ?: return
        if (data.isEmpty()) return

        val buf = router.acquireBuffer()
        buf.clear()
        buf.put(data)
        buf.flip()

        router.enqueuePacket(buf)
    }

    // ──────────────────────────────────────────────
    //  PPP Frame Transmission
    // ──────────────────────────────────────────────

    /**
     * Wraps a PPP payload in an SSTP data message and sends it to the client.
     *
     * The SSTP data frame format:
     * ```
     * [0x10] [0x00] [length-hi] [length-lo] [PPP-protocol-hi] [PPP-protocol-lo] [payload…]
     * ```
     *
     * @param protocol The PPP protocol ID (e.g., [PPP_LCP], [PPP_IPCP]).
     * @param data     The PPP payload bytes.
     */
    private fun sendPppDataFrame(protocol: Int, data: ByteArray) {
        // SSTP data header (4 bytes) + PPP protocol (2 bytes) + payload
        val totalLen = 4 + 2 + data.size
        val frame = ByteArray(totalLen)

        // SSTP header
        frame[0] = 0x10.toByte()                    // Version (data message)
        frame[1] = 0x00.toByte()                    // Data (not control)
        frame[2] = ((totalLen shr 8) and 0xFF).toByte()
        frame[3] = (totalLen and 0xFF).toByte()

        // PPP protocol field
        frame[4] = ((protocol shr 8) and 0xFF).toByte()
        frame[5] = (protocol and 0xFF).toByte()

        // PPP payload
        System.arraycopy(data, 0, frame, 6, data.size)

        synchronizedWrite(frame)
    }

    // ──────────────────────────────────────────────
    //  I/O Utilities
    // ──────────────────────────────────────────────

    /**
     * Writes data to the SSL output stream in a thread-safe manner.
     *
     * @param data The bytes to write.
     */
    private fun synchronizedWrite(data: ByteArray) {
        synchronized(writeLock) {
            try {
                outputStream.write(data)
                outputStream.flush()
            } catch (e: IOException) {
                if (running.get()) {
                    Log.e(TAG, "Write error: ${e.message}")
                    running.set(false)
                }
            }
        }
    }

    /**
     * Reads exactly [length] bytes from the input stream into [buffer].
     *
     * @param buffer The destination buffer.
     * @param offset Starting offset in the buffer.
     * @param length Number of bytes to read.
     * @return `true` if all bytes were read, `false` on EOF or error.
     */
    private fun readFully(buffer: ByteArray, offset: Int, length: Int): Boolean {
        var totalRead = 0
        while (totalRead < length && running.get()) {
            val bytesRead = try {
                inputStream.read(buffer, offset + totalRead, length - totalRead)
            } catch (e: IOException) {
                if (running.get()) {
                    Log.e(TAG, "Read error: ${e.message}")
                }
                return false
            }
            if (bytesRead == -1) return false
            totalRead += bytesRead
        }
        return totalRead == length
    }

    // ──────────────────────────────────────────────
    //  Cleanup
    // ──────────────────────────────────────────────

    /**
     * Releases all resources associated with this SSTP session:
     * the SSL socket, the NIO router, and any allocated buffers.
     */
    private fun cleanup() {
        running.set(false)

        // Shutdown NIO router
        try {
            nioRouter?.shutdown()
        } catch (e: Exception) {
            Log.w(TAG, "Error shutting down NIO router: ${e.message}")
        }
        nioRouter = null

        // Close SSL socket
        try {
            if (!sslSocket.isClosed) {
                sslSocket.close()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error closing SSL socket: ${e.message}")
        }

        Log.d(TAG, "Cleanup complete for ${ipToString(assignedClientIp)}")
    }

    // ──────────────────────────────────────────────
    //  Utility
    // ──────────────────────────────────────────────

    /**
     * Converts a 32-bit integer IP address to dotted-decimal string notation.
     */
    private fun ipToString(ip: Int): String {
        return "${(ip shr 24) and 0xFF}.${(ip shr 16) and 0xFF}." +
                "${(ip shr 8) and 0xFF}.${ip and 0xFF}"
    }
}

package com.example.upipos.connectivity.sstp

import android.util.Log
import com.example.upipos.connectivity.nio.NioRouter
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Handles a raw PPP-over-TCP connection (HDLC framing standard RFC 1662).
 * Sniffs raw async PPP frames delimited by '~' (126), performs unescaping,
 * handles negotiation (LCP, PAP, CHAP, IPCP), and forwards IPv4 data to NioRouter.
 *
 * Ported from NetShare's d2/h.java.
 */
class PppOverTcpHandler(
    private val socket: Socket,
    private val onFinished: ((PppOverTcpHandler) -> Unit)? = null
) : Runnable {

    companion object {
        private const val TAG = "PppOverTcpHandler"
        private const val PPP_LCP = 0xC021
        private const val PPP_PAP = 0xC023
        private const val PPP_CHAP = 0xC223
        private const val PPP_IPCP = 0x8021
        private const val PPP_IPV4 = 0x0021

        private const val LCP_CONF_REQ = 1
        private const val LCP_CONF_ACK = 2
        private const val LCP_ECHO_REQ = 9
        private const val LCP_ECHO_REP = 10
    }

    private val running = AtomicBoolean(true)
    private var nioRouter: NioRouter? = null
    private var outputStream: OutputStream? = null

    // IP Negotiation state
    private val clientIp = 0xC0A83102.toInt() // 192.168.49.2
    private val serverIp = 0xC0A83101.toInt() // 192.168.49.1

    override fun run() {
        Log.i(TAG, "Raw PPP session started from ${socket.remoteSocketAddress}")
        try {
            outputStream = socket.getOutputStream()
            val input = DataInputStream(socket.getInputStream())
            val bis = BufferedInputStream(input)

            // Setup NIO router in PPP mode
            nioRouter = NioRouter(
                packetWriter = { buf ->
                    // Packet output back to client: wrap in PPP frame and escape
                    val pkt = ByteArray(buf.remaining())
                    buf.get(pkt)
                    sendPppFrame(PPP_IPV4, pkt)
                    0
                },
                mode = NioRouter.RouterMode.PPP
            )
            nioRouter!!.start()

            socket.tcpNoDelay = true
            socket.keepAlive = true

            val buffer = ByteArray(10200)
            val header = ByteArray(2)

            while (running.get() && !socket.isClosed) {
                if (bis.read(header, 0, 2) < 2) break
                var len = 2
                buffer[0] = header[0]
                buffer[1] = header[1]

                // Read until ending frame delimiter '~' (126)
                if (buffer[1] != 126.toByte()) {
                    while (running.get()) {
                        val b = bis.read()
                        if (b == -1) break
                        if (b == 126 || len >= 10000) break
                        buffer[len++] = b.toByte()
                    }
                }

                if (len > 2) {
                    val frame = ByteArray(len)
                    System.arraycopy(buffer, 0, frame, 0, len)
                    processHdlcFrame(frame)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "PPP session exception: ${e.message}")
        } finally {
            shutdown()
        }
    }

    private fun processHdlcFrame(frame: ByteArray) {
        // Unescape the raw HDLC frame
        val unescaped = unescapeHdlc(frame)
        if (unescaped.size < 4) return

        // Extract PPP protocol (usually 2 bytes)
        val proto = ((unescaped[0].toInt() and 0xFF) shl 8) or (unescaped[1].toInt() and 0xFF)
        val payload = ByteArray(unescaped.size - 2)
        System.arraycopy(unescaped, 2, payload, 0, payload.size)

        when (proto) {
            PPP_LCP -> handleLcp(payload)
            PPP_PAP -> handlePap(payload)
            PPP_CHAP -> handleChap(payload)
            PPP_IPCP -> handleIpcp(payload)
            PPP_IPV4 -> handleIpv4(payload)
        }
    }

    private fun handleLcp(data: ByteArray) {
        if (data.size < 4) return
        val code = data[0].toInt() and 0xFF
        val id = data[1]
        when (code) {
            LCP_CONF_REQ -> {
                // Echo back Configure-ACK
                val ack = data.copyOf()
                ack[0] = LCP_CONF_ACK.toByte()
                sendPppFrame(PPP_LCP, ack)
            }
            LCP_ECHO_REQ -> {
                // Respond Echo-Reply
                val reply = data.copyOf()
                reply[0] = LCP_ECHO_REP.toByte()
                sendPppFrame(PPP_LCP, reply)
            }
        }
    }

    private fun handlePap(data: ByteArray) {
        if (data.size < 2) return
        val id = data[1]
        // PAP Auth Request -> reply Auth ACK
        val welcome = "Welcome".toByteArray(Charsets.US_ASCII)
        val ack = ByteArray(4 + 1 + welcome.size)
        ack[0] = 0x02 // Auth ACK
        ack[1] = id
        val len = ack.size
        ack[2] = ((len shr 8) and 0xFF).toByte()
        ack[3] = (len and 0xFF).toByte()
        ack[4] = welcome.size.toByte()
        System.arraycopy(welcome, 0, ack, 5, welcome.size)
        sendPppFrame(PPP_PAP, ack)
    }

    private fun handleChap(data: ByteArray) {
        if (data.size < 2) return
        val id = data[1]
        // Respond success (code 0x03)
        val success = ByteArray(4)
        success[0] = 0x03
        success[1] = id
        success[2] = 0
        success[3] = 4
        sendPppFrame(PPP_CHAP, success)
    }

    private fun handleIpcp(data: ByteArray) {
        if (data.size < 4) return
        val code = data[0].toInt() and 0xFF
        val id = data[1]
        if (code == 1) {
            // IPCP Request: send ACK with client IP and primary DNS
            val ack = ByteArray(data.size)
            System.arraycopy(data, 0, ack, 0, data.size)
            ack[0] = 2 // Configure-ACK

            // Find IP options and set client/server IPs
            var pos = 4
            while (pos < data.size - 2) {
                val optType = data[pos].toInt() and 0xFF
                val optLen = data[pos + 1].toInt() and 0xFF
                if (optType == 3) { // IP Address
                    ack[pos + 2] = ((clientIp shr 24) and 0xFF).toByte()
                    ack[pos + 3] = ((clientIp shr 16) and 0xFF).toByte()
                    ack[pos + 4] = ((clientIp shr 8) and 0xFF).toByte()
                    ack[pos + 5] = (clientIp and 0xFF).toByte()
                }
                pos += optLen
            }
            sendPppFrame(PPP_IPCP, ack)
        }
    }

    private fun handleIpv4(data: ByteArray) {
        val buf = ByteBuffer.wrap(data)
        nioRouter?.enqueuePacket(buf)
    }

    private fun sendPppFrame(protocol: Int, payload: ByteArray) {
        val pppPacket = ByteArray(2 + payload.size)
        pppPacket[0] = ((protocol shr 8) and 0xFF).toByte()
        pppPacket[1] = (protocol and 0xFF).toByte()
        System.arraycopy(payload, 0, pppPacket, 2, payload.size)

        // Escape and frame standard HDLC
        val escaped = escapeHdlc(pppPacket)
        synchronizedWrite(escaped)
    }

    private fun synchronizedWrite(data: ByteArray) {
        try {
            outputStream?.let {
                synchronized(it) {
                    it.write(data)
                    it.flush()
                }
            }
        } catch (_: IOException) {}
    }

    private fun unescapeHdlc(frame: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < frame.size) {
            val b = frame[i]
            if (b == 126.toByte()) {
                i++
                continue
            }
            if (b == 125.toByte() && i + 1 < frame.size) {
                out.write((frame[i + 1].toInt() xor 32))
                i += 2
            } else {
                out.write(b.toInt())
                i++
            }
        }
        return out.toByteArray()
    }

    private fun escapeHdlc(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(126) // starting flag
        for (b in data) {
            if (b == 125.toByte() || b == 126.toByte() || (b.toInt() and 0xFF) < 32) {
                out.write(125)
                out.write((b.toInt() xor 32))
            } else {
                out.write(b.toInt())
            }
        }
        // compute FCS placeholder
        out.write(0)
        out.write(0)
        out.write(126) // ending flag
        return out.toByteArray()
    }

    fun shutdown() {
        if (running.getAndSet(false)) {
            try { socket.close() } catch (_: Exception) {}
            nioRouter?.shutdown()
            nioRouter = null
            onFinished?.invoke(this)
        }
    }

    private class ByteArrayOutputStream : java.io.ByteArrayOutputStream()
}

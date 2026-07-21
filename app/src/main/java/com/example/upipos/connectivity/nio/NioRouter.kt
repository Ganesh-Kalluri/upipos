package com.example.upipos.connectivity.nio

import android.util.Log
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectableChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * User-space NAT engine using Java NIO Selector.
 * Translates raw IP packets between connected Wi-Fi Direct clients
 * and the phone's internet connection.
 *
 * Ported from NetShare's b2/e.java.
 *
 * Three operating modes:
 * - LOCAL_ROUTER: Accepts packets from Wi-Fi Direct clients via UDP port 6000
 * - LOCAL_VPN: Reads packets from TUN interface (VPN client mode)
 * - PPP: Receives packets from PPP tunnel (SSTP VPN server)
 */
class NioRouter(
    private val packetWriter: PacketWriter?,
    val mode: RouterMode
) : Thread("NioRouter-${mode.name}") {

    companion object {
        private const val TAG = "NioRouter"
        private const val SELECTOR_TIMEOUT = 50L        // ms
        private const val SESSION_CLEANUP_INTERVAL = 15000L // ms
        private const val UDP_SESSION_TIMEOUT = 18000L   // ms
        private const val DNS_QUERY_TIMEOUT = 10000L     // ms
        private const val MAX_UDP_SESSIONS = 300
        private const val TCP_INITIAL_SEQ = 1000L
        private const val TCP_SESSION_BUFFER_SIZE = 66560 // 65KB
        private const val DNS_PORT = 53

        // Traffic counters
        @Volatile var totalUdpBytes = 0L
        @Volatile var totalTcpBytes = 0L
        @Volatile var udpSessionCount = 0L
        @Volatile var dnsSessionCount = 0L
        @Volatile var tcpSessionCount = 0L

        fun resetCounters() {
            totalUdpBytes = 0; totalTcpBytes = 0
            udpSessionCount = 0; dnsSessionCount = 0; tcpSessionCount = 0
        }
    }

    /** Callback for writing packets back to the TUN interface (VPN mode). */
    fun interface PacketWriter {
        fun write(buffer: ByteBuffer): Int
    }

    /** Callback for protecting sockets from VPN routing loops. */
    interface VpnProtect {
        fun protectSocket(socket: Socket): Boolean
        fun protectDatagramChannel(channel: DatagramChannel): Boolean
    }

    enum class RouterMode(val bufferSize: Int, val listenPort: Int) {
        LOCAL_VPN(10240, 6001),
        LOCAL_ROUTER(10240, 6000),
        PPP(1500, 0)
    }

    // --- Session data classes ---

    data class SessionKey(
        val srcIp: Int, val srcPort: Int,
        val dstIp: Int, val dstPort: Int
    )

    private class TcpSession(
        val key: SessionKey,
        val channel: SocketChannel,
        val writeBuffer: ByteBuffer,
        var expectedClientSeq: Long,
        var serverSeq: Long = TCP_INITIAL_SEQ,
        var clientAck: Long = 0L,
        var clientWindow: Int = 0,
        var isWritePending: Boolean = false,
        var selectionKey: SelectionKey? = null,
        var socks5State: Int = 0, // 0=normal, 1=awaiting auth, 2=awaiting connect
        var lastActivity: Long = System.currentTimeMillis(),
        val senderAddress: InetSocketAddress? = null
    )

    private class UdpSession(
        val key: SessionKey,
        val channel: DatagramChannel,
        var lastActivity: Long = System.currentTimeMillis(),
        val senderAddress: InetSocketAddress? = null
    )

    private class DnsPendingQuery(
        val srcIp: Int, val srcPort: Int,
        val dstIp: Int, val originalTxnId: Int,
        val timestamp: Long = System.currentTimeMillis(),
        val senderAddress: InetSocketAddress? = null
    )

    /** Marker object to identify the DNS DatagramChannel in selection keys. */
    private class DnsMarker

    // --- State ---
    @Volatile private var running = true
    private val selector: Selector = Selector.open()
    private val mainChannel: DatagramChannel  // receives packets from clients
    private val dnsChannel: DatagramChannel   // forwards DNS queries

    // Session maps
    private val tcpSessions = ConcurrentHashMap<SessionKey, TcpSession>()
    private val udpSessions = ConcurrentHashMap<SessionKey, UdpSession>()
    private val dnsPending = ConcurrentHashMap<Short, DnsPendingQuery>()

    // Buffer pools
    private val packetBufferPool = ConcurrentLinkedQueue<ByteBuffer>()
    private val tcpBufferPool = ConcurrentLinkedQueue<ByteBuffer>()

    // Packet queue (VPN mode — external threads enqueue TUN packets)
    val packetQueue = ConcurrentLinkedQueue<ByteBuffer>()

    // SOCKS5 proxy for VPN mode
    private var socks5Proxy: InetSocketAddress? = null
    private var vpnProtect: VpnProtect? = null

    // DNS transaction ID counter
    private var dnsIdCounter = 0

    // Last cleanup timestamp
    private var lastCleanup = System.currentTimeMillis()

    init {
        mainChannel = DatagramChannel.open()
        mainChannel.socket().bind(InetSocketAddress(mode.listenPort))
        mainChannel.configureBlocking(false)
        mainChannel.register(selector, SelectionKey.OP_READ, null)

        dnsChannel = DatagramChannel.open()
        dnsChannel.socket().bind(InetSocketAddress(0))
        dnsChannel.configureBlocking(false)
        dnsChannel.register(selector, SelectionKey.OP_READ, DnsMarker())

        isDaemon = true
        Log.i(TAG, "NioRouter created in ${mode.name} mode, listening on port ${mode.listenPort}")
    }

    // --- Public API ---

    /** Initialize VPN mode with SOCKS5 proxy and socket protection. */
    fun initVpnMode(protect: VpnProtect, socksProxy: InetSocketAddress) {
        this.vpnProtect = protect
        this.socks5Proxy = socksProxy
        // Protect our own channels from VPN routing
        protect.protectDatagramChannel(mainChannel)
        protect.protectDatagramChannel(dnsChannel)
    }

    /** Enqueue a raw IP packet for processing (used by VPN TUN reader). */
    fun enqueuePacket(buf: ByteBuffer) {
        packetQueue.offer(buf)
        selector.wakeup()
    }

    /** Acquire a buffer from the pool (or allocate a new one). */
    fun acquireBuffer(): ByteBuffer {
        return packetBufferPool.poll()?.also { it.clear() }
            ?: ByteBuffer.allocateDirect(mode.bufferSize)
    }

    /** Return a buffer to the pool. */
    private fun releaseBuffer(buf: ByteBuffer) {
        buf.clear()
        packetBufferPool.offer(buf)
    }

    private fun acquireTcpBuffer(): ByteBuffer {
        return tcpBufferPool.poll()?.also { it.clear() }
            ?: ByteBuffer.allocateDirect(TCP_SESSION_BUFFER_SIZE)
    }

    /** Shutdown the router and release all resources. */
    fun shutdown() {
        running = false
        selector.wakeup()
        try { mainChannel.close() } catch (_: Exception) {}
        try { dnsChannel.close() } catch (_: Exception) {}

        tcpSessions.values.forEach { session ->
            try { session.channel.close() } catch (_: Exception) {}
        }
        udpSessions.values.forEach { session ->
            try { session.channel.close() } catch (_: Exception) {}
        }
        tcpSessions.clear()
        udpSessions.clear()
        dnsPending.clear()

        try { selector.close() } catch (_: Exception) {}
        Log.i(TAG, "NioRouter shutdown complete")
    }

    // --- Main Selector Loop ---

    override fun run() {
        Log.i(TAG, "NioRouter selector loop started")
        try {
            while (running) {
                val ready = selector.select(SELECTOR_TIMEOUT)
                val now = System.currentTimeMillis()

                // Periodic cleanup of stale sessions
                if (now - lastCleanup > SESSION_CLEANUP_INTERVAL) {
                    cleanupStaleSessions(now)
                    cleanupDnsEntries(now)
                    lastCleanup = now
                }

                // Drain queued packets (from VPN TUN or external source)
                drainPacketQueue()

                if (ready > 0) {
                    val keyIter = selector.selectedKeys().iterator()
                    while (keyIter.hasNext()) {
                        val key = keyIter.next()
                        keyIter.remove()
                        if (!key.isValid) continue

                        try {
                            val attachment = key.attachment()
                            when {
                                attachment is DnsMarker -> handleDnsResponse()
                                attachment == null && key.isReadable -> handleIncomingPacket()
                                attachment is TcpSession -> handleTcpKey(key, attachment)
                                attachment is UdpSession && key.isReadable -> handleUdpResponse(attachment)
                            }
                        } catch (e: IOException) {
                            val att = key.attachment()
                            if (att is TcpSession) {
                                sendRst(att)
                                closeTcpSession(att)
                            } else if (att is UdpSession) {
                                closeUdpSession(att)
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Error processing key: ${e.message}")
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "NioRouter loop error: ${e.message}", e)
        } finally {
            shutdown()
        }
        Log.i(TAG, "NioRouter selector loop ended")
    }

    // --- Packet Input ---

    /** Read an incoming IP packet from the main DatagramChannel (LOCAL_ROUTER mode). */
    private fun handleIncomingPacket() {
        val buf = acquireBuffer()
        val sender = mainChannel.receive(buf) as? InetSocketAddress ?: run {
            releaseBuffer(buf); return
        }
        buf.flip()
        if (buf.remaining() < IpPacketBuilder.IP_HEADER_SIZE) {
            releaseBuffer(buf); return
        }
        routePacket(buf, sender)
    }

    /** Drain VPN TUN packet queue. */
    private fun drainPacketQueue() {
        var packet = packetQueue.poll()
        while (packet != null) {
            if (packet.remaining() >= IpPacketBuilder.IP_HEADER_SIZE) {
                routePacket(packet, null)
            } else {
                releaseBuffer(packet)
            }
            packet = packetQueue.poll()
        }
    }

    /** Route a raw IP packet to the appropriate handler. */
    private fun routePacket(buf: ByteBuffer, sender: InetSocketAddress?) {
        val versionAndIhl = buf.get(buf.position()).toInt() and 0xFF
        val version = (versionAndIhl shr 4) and 0x0F
        if (version != 4) { releaseBuffer(buf); return } // IPv4 only

        val protocol = buf.get(buf.position() + 9).toInt() and 0xFF
        when (protocol) {
            IpPacketBuilder.PROTO_TCP -> handleTcpPacket(buf, sender)
            IpPacketBuilder.PROTO_UDP -> handleUdpPacket(buf, sender)
            else -> releaseBuffer(buf)
        }
    }

    // --- TCP Handling ---

    /** Process an incoming TCP packet (SYN, ACK, FIN, RST, data). */
    private fun handleTcpPacket(buf: ByteBuffer, sender: InetSocketAddress?) {
        val base = buf.position()
        val srcIp = buf.getInt(base + 12)
        val dstIp = buf.getInt(base + 16)
        val srcPort = buf.getShort(base + 20).toInt() and 0xFFFF
        val dstPort = buf.getShort(base + 22).toInt() and 0xFFFF
        val seqNum = buf.getInt(base + 24).toLong() and 0xFFFFFFFFL
        val ackNum = buf.getInt(base + 28).toLong() and 0xFFFFFFFFL
        val dataOffset = ((buf.get(base + 32).toInt() and 0xF0) shr 4) * 4
        val flags = buf.get(base + 33).toInt() and 0xFF
        val windowSize = buf.getShort(base + 34).toInt() and 0xFFFF
        val totalLen = buf.getShort(base + 2).toInt() and 0xFFFF
        val payloadLen = totalLen - IpPacketBuilder.IP_HEADER_SIZE - dataOffset

        val key = SessionKey(srcIp, srcPort, dstIp, dstPort)
        val session = tcpSessions[key]

        val isSyn = flags and IpPacketBuilder.TCP_SYN != 0
        val isAck = flags and IpPacketBuilder.TCP_ACK != 0
        val isFin = flags and IpPacketBuilder.TCP_FIN != 0
        val isRst = flags and IpPacketBuilder.TCP_RST != 0

        if (session == null) {
            if (!isSyn) {
                // No session and not a SYN — send RST
                sendRstPacket(dstIp, srcIp, dstPort, srcPort, ackNum, seqNum + payloadLen, sender)
                releaseBuffer(buf)
                return
            }
            // New SYN — create TCP session
            createTcpSession(key, srcIp, dstIp, srcPort, dstPort, seqNum, windowSize, sender)
            releaseBuffer(buf)
            return
        }

        // RST from client
        if (isRst) {
            closeTcpSession(session)
            releaseBuffer(buf)
            return
        }

        // FIN from client
        if (isFin) {
            session.expectedClientSeq = session.expectedClientSeq + 1
            sendTcpResponse(session, IpPacketBuilder.TCP_ACK, null)
            closeTcpSession(session)
            releaseBuffer(buf)
            return
        }

        // ACK with data
        if (isAck && payloadLen > 0) {
            session.lastActivity = System.currentTimeMillis()
            session.clientWindow = windowSize
            session.clientAck = ackNum

            // Extract payload
            val payloadOffset = base + IpPacketBuilder.IP_HEADER_SIZE + dataOffset
            val payload = ByteArray(payloadLen)
            val savedPos = buf.position()
            buf.position(payloadOffset)
            buf.get(payload)
            buf.position(savedPos)

            // Forward to remote server
            try {
                val writeBuf = ByteBuffer.wrap(payload)
                while (writeBuf.hasRemaining()) {
                    session.channel.write(writeBuf)
                }
                session.expectedClientSeq = session.expectedClientSeq + payloadLen
                totalTcpBytes += payloadLen
                sendTcpResponse(session, IpPacketBuilder.TCP_ACK, null)
            } catch (e: IOException) {
                sendRst(session)
                closeTcpSession(session)
            }
        } else if (isAck) {
            // Pure ACK — update ack number
            session.clientAck = ackNum
            session.clientWindow = windowSize
            session.lastActivity = System.currentTimeMillis()
        }

        releaseBuffer(buf)
    }

    /** Create a new TCP session for a SYN packet. */
    private fun createTcpSession(
        key: SessionKey, srcIp: Int, dstIp: Int,
        srcPort: Int, dstPort: Int,
        clientSeq: Long, windowSize: Int,
        sender: InetSocketAddress?
    ) {
        try {
            val channel = SocketChannel.open()
            channel.configureBlocking(false)
            channel.socket().tcpNoDelay = true
            channel.socket().keepAlive = true

            // Protect from VPN loop if in VPN mode
            vpnProtect?.protectSocket(channel.socket())

            // Connect to target (or SOCKS5 proxy)
            val target = socks5Proxy ?: InetSocketAddress(
                InetAddress.getByAddress(intToBytes(dstIp)), dstPort
            )
            channel.connect(target)

            val session = TcpSession(
                key = key,
                channel = channel,
                writeBuffer = acquireTcpBuffer(),
                expectedClientSeq = clientSeq + 1, // SYN consumes 1
                clientWindow = windowSize,
                senderAddress = sender
            )

            tcpSessions[key] = session
            session.selectionKey = channel.register(selector, SelectionKey.OP_CONNECT, session)
            tcpSessionCount++

            Log.d(TAG, "TCP SYN: ${IpPacketBuilder.intToIpString(srcIp)}:$srcPort -> ${IpPacketBuilder.intToIpString(dstIp)}:$dstPort")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create TCP session: ${e.message}")
            sendRstPacket(dstIp, srcIp, dstPort, srcPort, 0, clientSeq + 1, sender)
        }
    }

    /** Handle SelectionKey events for a TCP session. */
    private fun handleTcpKey(key: SelectionKey, session: TcpSession) {
        if (key.isConnectable) finishTcpConnect(session)
        if (key.isValid && key.isReadable) readFromServer(session)
        if (key.isValid && key.isWritable) flushPendingWrite(session)
    }

    /** Complete a non-blocking TCP connect. */
    private fun finishTcpConnect(session: TcpSession) {
        try {
            session.channel.finishConnect()
            session.selectionKey?.interestOps(SelectionKey.OP_READ)

            if (socks5Proxy == null) {
                // Direct connection — send SYN+ACK
                sendTcpResponse(session, IpPacketBuilder.TCP_SYN or IpPacketBuilder.TCP_ACK, null)
                session.serverSeq++
            } else {
                // SOCKS5 proxy — send greeting + connect request
                val dstIpBytes = intToBytes(session.key.dstIp)
                val greeting = byteArrayOf(0x05, 0x01, 0x00) // version 5, 1 method, no auth
                val connectReq = byteArrayOf(
                    0x05, 0x01, 0x00, 0x01, // version 5, CONNECT, reserved, IPv4
                    dstIpBytes[0], dstIpBytes[1], dstIpBytes[2], dstIpBytes[3],
                    ((session.key.dstPort shr 8) and 0xFF).toByte(),
                    (session.key.dstPort and 0xFF).toByte()
                )
                session.channel.write(ByteBuffer.wrap(greeting + connectReq))
                session.socks5State = 1
            }
        } catch (e: IOException) {
            sendRst(session)
            closeTcpSession(session)
        }
    }

    /** Read data arriving from the remote server. */
    private fun readFromServer(session: TcpSession) {
        val buf = ByteBuffer.allocate(mode.bufferSize)
        val bytesRead = try {
            session.channel.read(buf)
        } catch (e: IOException) {
            -1
        }

        if (bytesRead == -1) {
            // Server closed connection — send FIN+ACK
            sendTcpResponse(session, IpPacketBuilder.TCP_FIN or IpPacketBuilder.TCP_ACK, null)
            session.serverSeq++
            closeTcpSession(session)
            return
        }

        if (bytesRead == 0) return

        buf.flip()
        session.lastActivity = System.currentTimeMillis()

        // Handle SOCKS5 handshake states
        if (session.socks5State > 0) {
            handleSocks5Handshake(session, buf, bytesRead)
            return
        }

        // Normal data — forward to client
        val payload = ByteArray(bytesRead)
        buf.get(payload)
        sendTcpResponse(session, IpPacketBuilder.TCP_ACK or IpPacketBuilder.TCP_PSH, payload)
        session.serverSeq += bytesRead
        totalTcpBytes += bytesRead
    }

    /** Handle SOCKS5 chaining handshake during TCP connect via proxy. */
    private fun handleSocks5Handshake(session: TcpSession, buf: ByteBuffer, bytesRead: Int) {
        when (session.socks5State) {
            1 -> {
                // Auth reply received — transition to state 2
                session.socks5State = 2
            }
            2 -> {
                // Connect reply received
                val replyCode = if (bytesRead > 1) buf.get(1).toInt() and 0xFF else 0xFF
                if (replyCode == 0x00) {
                    // Success — send SYN+ACK to client
                    sendTcpResponse(session, IpPacketBuilder.TCP_SYN or IpPacketBuilder.TCP_ACK, null)
                    session.serverSeq++
                    session.socks5State = 0
                } else {
                    // Failure — send RST
                    sendRst(session)
                    closeTcpSession(session)
                }
            }
        }
    }

    /** Flush pending writes on a writable channel. */
    private fun flushPendingWrite(session: TcpSession) {
        if (session.isWritePending) {
            try {
                session.writeBuffer.flip()
                session.channel.write(session.writeBuffer)
                session.writeBuffer.compact()
                if (!session.writeBuffer.hasRemaining()) {
                    session.isWritePending = false
                    session.selectionKey?.interestOps(SelectionKey.OP_READ)
                }
            } catch (e: IOException) {
                sendRst(session)
                closeTcpSession(session)
            }
        }
    }

    /** Build and send a TCP response packet to the client. */
    private fun sendTcpResponse(session: TcpSession, flags: Int, payload: ByteArray?) {
        val pkt = IpPacketBuilder.buildTcpPacket(
            srcIp = session.key.dstIp,    // swap: we respond as the server
            dstIp = session.key.srcIp,
            srcPort = session.key.dstPort,
            dstPort = session.key.srcPort,
            seqNum = session.serverSeq,
            ackNum = session.expectedClientSeq,
            flags = flags,
            windowSize = 65535,
            payload = payload
        )
        outputPacket(pkt, session.senderAddress)
    }

    /** Send a RST for an existing session. */
    private fun sendRst(session: TcpSession) {
        val pkt = IpPacketBuilder.buildRstPacket(
            srcIp = session.key.dstIp,
            dstIp = session.key.srcIp,
            srcPort = session.key.dstPort,
            dstPort = session.key.srcPort,
            seqNum = session.serverSeq,
            ackNum = session.expectedClientSeq
        )
        outputPacket(pkt, session.senderAddress)
    }

    /** Send a standalone RST (no session). */
    private fun sendRstPacket(
        srcIp: Int, dstIp: Int, srcPort: Int, dstPort: Int,
        seqNum: Long, ackNum: Long, sender: InetSocketAddress?
    ) {
        val pkt = IpPacketBuilder.buildRstPacket(srcIp, dstIp, srcPort, dstPort, seqNum, ackNum)
        outputPacket(pkt, sender)
    }

    /** Close and clean up a TCP session. */
    private fun closeTcpSession(session: TcpSession) {
        tcpSessions.remove(session.key)
        session.selectionKey?.cancel()
        try { session.channel.close() } catch (_: Exception) {}
        tcpBufferPool.offer(session.writeBuffer)
    }

    // --- UDP Handling ---

    /** Process an incoming UDP packet. */
    private fun handleUdpPacket(buf: ByteBuffer, sender: InetSocketAddress?) {
        val base = buf.position()
        val srcIp = buf.getInt(base + 12)
        val dstIp = buf.getInt(base + 16)
        val srcPort = buf.getShort(base + 20).toInt() and 0xFFFF
        val dstPort = buf.getShort(base + 22).toInt() and 0xFFFF
        val udpLen = buf.getShort(base + 24).toInt() and 0xFFFF
        val payloadLen = udpLen - IpPacketBuilder.UDP_HEADER_SIZE

        if (payloadLen <= 0) { releaseBuffer(buf); return }

        // DNS interception
        if (dstPort == DNS_PORT) {
            interceptDns(buf, base, srcIp, srcPort, dstIp, payloadLen, sender)
            return
        }

        // Regular UDP
        val key = SessionKey(srcIp, srcPort, dstIp, dstPort)
        var session = udpSessions[key]

        if (session == null) {
            if (udpSessions.size >= MAX_UDP_SESSIONS) {
                releaseBuffer(buf); return
            }
            try {
                val channel = DatagramChannel.open()
                channel.socket().bind(InetSocketAddress(0))
                channel.configureBlocking(false)
                vpnProtect?.protectDatagramChannel(channel)
                channel.connect(InetSocketAddress(InetAddress.getByAddress(intToBytes(dstIp)), dstPort))
                session = UdpSession(key, channel, senderAddress = sender)
                udpSessions[key] = session
                channel.register(selector, SelectionKey.OP_READ, session)
                udpSessionCount++
            } catch (e: Exception) {
                Log.e(TAG, "Failed to create UDP session: ${e.message}")
                releaseBuffer(buf); return
            }
        }

        // Forward payload
        val payload = ByteArray(payloadLen)
        val savedPos = buf.position()
        buf.position(base + IpPacketBuilder.IP_HEADER_SIZE + IpPacketBuilder.UDP_HEADER_SIZE)
        buf.get(payload)
        buf.position(savedPos)

        try {
            session.channel.write(ByteBuffer.wrap(payload))
            session.lastActivity = System.currentTimeMillis()
            totalUdpBytes += payloadLen
        } catch (e: IOException) {
            closeUdpSession(session)
        }
        releaseBuffer(buf)
    }

    /** Read a UDP response from a remote server and forward to client. */
    private fun handleUdpResponse(session: UdpSession) {
        val buf = ByteBuffer.allocate(mode.bufferSize)
        val bytesRead = try {
            session.channel.read(buf)
        } catch (_: IOException) { -1 }

        if (bytesRead <= 0) return

        buf.flip()
        val payload = ByteArray(bytesRead)
        buf.get(payload)

        // Build response packet (swap src/dst)
        val pkt = IpPacketBuilder.buildUdpPacket(
            srcIp = session.key.dstIp,
            dstIp = session.key.srcIp,
            srcPort = session.key.dstPort,
            dstPort = session.key.srcPort,
            payload = payload
        )
        outputPacket(pkt, session.senderAddress)
        session.lastActivity = System.currentTimeMillis()
        totalUdpBytes += bytesRead
    }

    /** Close and clean up a UDP session. */
    private fun closeUdpSession(session: UdpSession) {
        udpSessions.remove(session.key)
        try { session.channel.close() } catch (_: Exception) {}
    }

    // --- DNS Interception ---

    /** Intercept an outgoing DNS query, rewrite transaction ID, forward. */
    private fun interceptDns(
        buf: ByteBuffer, base: Int,
        srcIp: Int, srcPort: Int, dstIp: Int,
        payloadLen: Int, sender: InetSocketAddress?
    ) {
        if (payloadLen < 2) { releaseBuffer(buf); return }

        // Read original transaction ID (first 2 bytes of UDP payload)
        val payloadOffset = base + IpPacketBuilder.IP_HEADER_SIZE + IpPacketBuilder.UDP_HEADER_SIZE
        val originalTxnId = buf.getShort(payloadOffset).toInt() and 0xFFFF

        // Generate new sequential transaction ID
        val newTxnId = (++dnsIdCounter and 0xFFFF).toShort()

        // Store pending query
        dnsPending[newTxnId] = DnsPendingQuery(
            srcIp = srcIp, srcPort = srcPort,
            dstIp = dstIp, originalTxnId = originalTxnId,
            senderAddress = sender
        )
        dnsSessionCount++

        // Rewrite transaction ID in packet
        buf.putShort(payloadOffset, newTxnId)

        // Extract DNS payload and forward
        val dnsPayload = ByteArray(payloadLen)
        val savedPos = buf.position()
        buf.position(payloadOffset)
        buf.get(dnsPayload)
        buf.position(savedPos)

        try {
            dnsChannel.send(
                ByteBuffer.wrap(dnsPayload),
                InetSocketAddress(InetAddress.getByAddress(intToBytes(dstIp)), DNS_PORT)
            )
        } catch (e: IOException) {
            Log.e(TAG, "DNS forward failed: ${e.message}")
        }

        releaseBuffer(buf)
    }

    /** Handle an incoming DNS response on the dnsChannel. */
    private fun handleDnsResponse() {
        val buf = ByteBuffer.allocate(mode.bufferSize)
        val sender = dnsChannel.receive(buf) as? InetSocketAddress ?: return
        buf.flip()

        if (buf.remaining() < 2) return

        // Look up pending query
        val rewrittenId = buf.getShort(0)
        val pending = dnsPending.remove(rewrittenId) ?: return

        // Restore original transaction ID
        buf.putShort(0, pending.originalTxnId.toShort())

        val dnsData = ByteArray(buf.remaining())
        buf.get(dnsData)

        // Build IP+UDP response packet
        val pkt = IpPacketBuilder.buildUdpPacket(
            srcIp = pending.dstIp,
            dstIp = pending.srcIp,
            srcPort = DNS_PORT,
            dstPort = pending.srcPort,
            payload = dnsData
        )
        outputPacket(pkt, pending.senderAddress)
    }

    // --- Session Cleanup ---

    private fun cleanupStaleSessions(now: Long) {
        val staleUdp = udpSessions.entries.filter { now - it.value.lastActivity > UDP_SESSION_TIMEOUT }
        staleUdp.forEach { (key, session) ->
            udpSessions.remove(key)
            try { session.channel.close() } catch (_: Exception) {}
        }

        val staleTcp = tcpSessions.entries.filter { now - it.value.lastActivity > UDP_SESSION_TIMEOUT }
        staleTcp.forEach { (key, session) ->
            sendRst(session)
            tcpSessions.remove(key)
            session.selectionKey?.cancel()
            try { session.channel.close() } catch (_: Exception) {}
            tcpBufferPool.offer(session.writeBuffer)
        }
    }

    private fun cleanupDnsEntries(now: Long) {
        val stale = dnsPending.entries.filter { now - it.value.timestamp > DNS_QUERY_TIMEOUT }
        stale.forEach { dnsPending.remove(it.key) }
    }

    // --- Packet Output ---

    /** Send a constructed IP packet to the client. */
    private fun outputPacket(buf: ByteBuffer, senderAddress: InetSocketAddress?) {
        try {
            when (mode) {
                RouterMode.LOCAL_ROUTER -> {
                    if (senderAddress != null) {
                        mainChannel.send(buf, senderAddress)
                    }
                }
                RouterMode.LOCAL_VPN -> {
                    packetWriter?.write(buf)
                }
                RouterMode.PPP -> {
                    packetWriter?.write(buf)
                }
            }
        } catch (e: IOException) {
            Log.e(TAG, "outputPacket error: ${e.message}")
        }
    }

    // --- Utility ---

    private fun intToBytes(ip: Int): ByteArray {
        return byteArrayOf(
            ((ip shr 24) and 0xFF).toByte(),
            ((ip shr 16) and 0xFF).toByte(),
            ((ip shr 8) and 0xFF).toByte(),
            (ip and 0xFF).toByte()
        )
    }
}

package com.example.upipos.connectivity

import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A production-quality SOCKS5 proxy server implementation compliant with RFC 1928.
 *
 * Supports all three SOCKS5 commands:
 * - **CONNECT** (0x01): Establishes a TCP connection to a target host and bridges data bidirectionally.
 * - **BIND** (0x02): Opens an ephemeral server socket for incoming connections (e.g., FTP data channels).
 * - **UDP ASSOCIATE** (0x03): Relays UDP datagrams with proper SOCKS5 UDP header encapsulation.
 *
 * Authentication: Only "No Authentication" (method 0x00) is supported.
 *
 * Usage:
 * ```kotlin
 * val server = Socks5Server(port = 8181)
 * server.start()
 * // ...
 * server.stop()
 * ```
 *
 * @param port The TCP port to listen on. Defaults to 8181.
 */
class Socks5Server(private val port: Int = 8181) {

    companion object {
        private const val TAG = "Socks5Server"

        // SOCKS5 protocol constants
        private const val SOCKS_VERSION: Byte = 0x05

        // Authentication methods
        private const val AUTH_NO_AUTH: Byte = 0x00
        private const val AUTH_NO_ACCEPTABLE: Byte = 0xFF.toByte()

        // Address types
        private const val ADDR_TYPE_IPV4: Byte = 0x01
        private const val ADDR_TYPE_DOMAIN: Byte = 0x03
        private const val ADDR_TYPE_IPV6: Byte = 0x04

        // Commands
        private const val CMD_CONNECT: Byte = 0x01
        private const val CMD_BIND: Byte = 0x02
        private const val CMD_UDP_ASSOCIATE: Byte = 0x03

        // Reply codes
        private const val REPLY_SUCCESS: Byte = 0x00
        private const val REPLY_GENERAL_FAILURE: Byte = 0x01
        private const val REPLY_HOST_UNREACHABLE: Byte = 0x04
        private const val REPLY_CONNECTION_REFUSED: Byte = 0x05
        private const val REPLY_CMD_NOT_SUPPORTED: Byte = 0x07
        private const val REPLY_ADDR_TYPE_NOT_SUPPORTED: Byte = 0x08

        // Buffer size for stream bridging
        private const val BUFFER_SIZE = 8192

        // UDP relay buffer size
        private const val UDP_BUFFER_SIZE = 65535

        // Timeout for BIND accept (30 seconds)
        private const val BIND_ACCEPT_TIMEOUT_MS = 30_000
    }

    private var serverSocket: ServerSocket? = null
    private var threadPool: ExecutorService? = null
    private val running = AtomicBoolean(false)

    /**
     * Starts the SOCKS5 proxy server.
     *
     * Binds to the configured [port] and begins accepting client connections.
     * Each connection is dispatched to a cached thread pool for concurrent handling.
     *
     * @throws IOException if the server socket cannot be bound.
     */
    fun start() {
        if (running.getAndSet(true)) {
            Log.w(TAG, "Server already running on port $port")
            return
        }

        val pool = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "Socks5-Worker").apply { isDaemon = true }
        }
        threadPool = pool

        pool.execute {
            try {
                val server = ServerSocket(port)
                serverSocket = server
                server.reuseAddress = true
                Log.i(TAG, "SOCKS5 server started on port $port")

                while (running.get()) {
                    try {
                        val clientSocket = server.accept()
                        Log.d(TAG, "Accepted connection from ${clientSocket.remoteSocketAddress}")
                        pool.execute { handleClient(clientSocket) }
                    } catch (e: SocketException) {
                        if (running.get()) {
                            Log.e(TAG, "Error accepting connection", e)
                        }
                        // If not running, the socket was closed intentionally
                    }
                }
            } catch (e: IOException) {
                Log.e(TAG, "Failed to start server on port $port", e)
                running.set(false)
            }
        }
    }

    /**
     * Stops the SOCKS5 proxy server.
     *
     * Closes the listening socket and shuts down the thread pool,
     * terminating all active client connections.
     */
    fun stop() {
        if (!running.getAndSet(false)) {
            Log.w(TAG, "Server is not running")
            return
        }

        try {
            serverSocket?.close()
            serverSocket = null
        } catch (e: IOException) {
            Log.e(TAG, "Error closing server socket", e)
        }

        threadPool?.shutdownNow()
        threadPool = null
        Log.i(TAG, "SOCKS5 server stopped")
    }

    /**
     * Handles a single SOCKS5 client connection through the full lifecycle:
     * authentication negotiation → request parsing → command execution.
     *
     * @param clientSocket The accepted client TCP socket.
     */
    internal fun handleClient(clientSocket: Socket) {
        try {
            clientSocket.use { socket ->
                val input = socket.getInputStream()
                val output = socket.getOutputStream()

                // Phase 1: Authentication negotiation
                if (!performHandshake(input, output)) {
                    Log.w(TAG, "Handshake failed for ${socket.remoteSocketAddress}")
                    return
                }

                // Phase 2: Read and process the SOCKS5 request
                processRequest(socket, input, output)
            }
        } catch (e: IOException) {
            Log.e(TAG, "Error handling client ${clientSocket.remoteSocketAddress}", e)
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error handling client ${clientSocket.remoteSocketAddress}", e)
        }
    }

    // ──────────────────────────────────────────────
    //  Authentication Negotiation
    // ──────────────────────────────────────────────

    /**
     * Performs the SOCKS5 authentication method negotiation.
     *
     * Reads the client's proposed authentication methods and selects
     * "No Authentication" (0x00) if available. Rejects the connection
     * if the client does not offer method 0x00.
     *
     * @param input  Client input stream.
     * @param output Client output stream.
     * @return `true` if negotiation succeeded and no-auth was selected.
     */
    private fun performHandshake(input: InputStream, output: OutputStream): Boolean {
        // Read SOCKS version
        val version = input.read()
        if (version != SOCKS_VERSION.toInt()) {
            Log.w(TAG, "Unsupported SOCKS version: $version")
            return false
        }

        // Read number of authentication methods
        val numMethods = input.read()
        if (numMethods <= 0) {
            Log.w(TAG, "No authentication methods offered")
            return false
        }

        // Read authentication method bytes
        val methods = ByteArray(numMethods)
        readFully(input, methods)

        // Check if no-auth (0x00) is among the offered methods
        val noAuthSupported = methods.any { it == AUTH_NO_AUTH }

        return if (noAuthSupported) {
            // Accept: version 5, method 0x00 (no authentication)
            output.write(byteArrayOf(SOCKS_VERSION, AUTH_NO_AUTH))
            output.flush()
            Log.d(TAG, "Authentication negotiated: No Auth")
            true
        } else {
            // Reject: no acceptable method
            output.write(byteArrayOf(SOCKS_VERSION, AUTH_NO_ACCEPTABLE))
            output.flush()
            Log.w(TAG, "No acceptable authentication method found")
            false
        }
    }

    // ──────────────────────────────────────────────
    //  Request Parsing & Dispatch
    // ──────────────────────────────────────────────

    /**
     * Reads and validates a SOCKS5 request, then dispatches to the
     * appropriate command handler (CONNECT, BIND, or UDP ASSOCIATE).
     *
     * Request format:
     * ```
     * +----+-----+-------+------+----------+----------+
     * |VER | CMD |  RSV  | ATYP | DST.ADDR | DST.PORT |
     * +----+-----+-------+------+----------+----------+
     * | 1  |  1  | X'00' |  1   | Variable |    2     |
     * +----+-----+-------+------+----------+----------+
     * ```
     *
     * @param clientSocket The client socket.
     * @param input        Client input stream.
     * @param output       Client output stream.
     */
    private fun processRequest(clientSocket: Socket, input: InputStream, output: OutputStream) {
        // Read fixed header: VER, CMD, RSV, ATYP
        val header = ByteArray(4)
        readFully(input, header)

        val version = header[0].toInt() and 0xFF
        val command = header[1]
        // header[2] is reserved (RSV)
        val addrType = header[3]

        // Validate version
        if (version != SOCKS_VERSION.toInt()) {
            Log.w(TAG, "Invalid SOCKS version in request: $version")
            sendReply(output, REPLY_GENERAL_FAILURE, ADDR_TYPE_IPV4, InetAddress.getLoopbackAddress(), 0)
            return
        }

        // Parse destination address based on address type
        val targetAddress: InetAddress
        val boundAddrType: Byte

        when (addrType) {
            ADDR_TYPE_IPV4 -> {
                val addrBytes = ByteArray(4)
                readFully(input, addrBytes)
                targetAddress = InetAddress.getByAddress(addrBytes)
                boundAddrType = ADDR_TYPE_IPV4
            }

            ADDR_TYPE_DOMAIN -> {
                val domainLength = input.read() and 0xFF
                val domainBytes = ByteArray(domainLength)
                readFully(input, domainBytes)
                val domainName = String(domainBytes, Charsets.US_ASCII)
                try {
                    targetAddress = InetAddress.getByName(domainName)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to resolve domain: $domainName", e)
                    sendReply(output, REPLY_HOST_UNREACHABLE, ADDR_TYPE_IPV4, InetAddress.getLoopbackAddress(), 0)
                    return
                }
                // Respond with the resolved address type
                boundAddrType = if (targetAddress.address.size == 4) ADDR_TYPE_IPV4 else ADDR_TYPE_IPV6
            }

            ADDR_TYPE_IPV6 -> {
                val addrBytes = ByteArray(16)
                readFully(input, addrBytes)
                targetAddress = InetAddress.getByAddress(addrBytes)
                boundAddrType = ADDR_TYPE_IPV6
            }

            else -> {
                Log.w(TAG, "Unsupported address type: ${addrType.toInt() and 0xFF}")
                sendReply(output, REPLY_ADDR_TYPE_NOT_SUPPORTED, ADDR_TYPE_IPV4, InetAddress.getLoopbackAddress(), 0)
                return
            }
        }

        // Read destination port (2 bytes, big-endian)
        val portHi = input.read() and 0xFF
        val portLo = input.read() and 0xFF
        val targetPort = (portHi shl 8) or portLo

        Log.d(TAG, "Request: cmd=${command.toInt() and 0xFF}, target=$targetAddress:$targetPort, addrType=${addrType.toInt() and 0xFF}")

        // Validate command and dispatch
        when (command) {
            CMD_CONNECT -> handleConnect(clientSocket, output, targetAddress, targetPort, boundAddrType)
            CMD_BIND -> handleBind(clientSocket, output, targetAddress, targetPort)
            CMD_UDP_ASSOCIATE -> handleUdpAssociate(clientSocket, input, output)
            else -> {
                Log.w(TAG, "Unsupported command: ${command.toInt() and 0xFF}")
                sendReply(output, REPLY_CMD_NOT_SUPPORTED, ADDR_TYPE_IPV4, InetAddress.getLoopbackAddress(), 0)
            }
        }
    }

    // ──────────────────────────────────────────────
    //  Command 0x01 — CONNECT
    // ──────────────────────────────────────────────

    /**
     * Handles a SOCKS5 CONNECT command.
     *
     * Opens a TCP connection to the specified target host and port,
     * sends a success reply to the client, then bridges data bidirectionally
     * between the client and the remote server using 8 KB buffers.
     *
     * @param clientSocket The client socket.
     * @param clientOut    Client output stream.
     * @param targetAddr   Resolved target IP address.
     * @param targetPort   Target port number.
     * @param addrType     Address type for the reply (IPv4 or IPv6).
     */
    private fun handleConnect(
        clientSocket: Socket,
        clientOut: OutputStream,
        targetAddr: InetAddress,
        targetPort: Int,
        addrType: Byte
    ) {
        val remoteSocket: Socket
        try {
            remoteSocket = Socket()
            remoteSocket.connect(InetSocketAddress(targetAddr, targetPort), 10_000)
        } catch (e: IOException) {
            Log.e(TAG, "CONNECT failed to $targetAddr:$targetPort", e)
            val replyCode = when {
                e.message?.contains("refused", ignoreCase = true) == true -> REPLY_CONNECTION_REFUSED
                e.message?.contains("unreachable", ignoreCase = true) == true -> REPLY_HOST_UNREACHABLE
                else -> REPLY_GENERAL_FAILURE
            }
            sendReply(clientOut, replyCode, ADDR_TYPE_IPV4, InetAddress.getLoopbackAddress(), 0)
            return
        }

        try {
            remoteSocket.use { remote ->
                val localAddr = remote.localAddress
                val localPort = remote.localPort

                // Send success reply with the bound address and port
                sendReply(clientOut, REPLY_SUCCESS, addrType, localAddr, localPort)
                Log.d(TAG, "CONNECT established: $targetAddr:$targetPort (bound $localAddr:$localPort)")

                // Bridge data bidirectionally
                bridgeStreams(clientSocket, remote)
            }
        } catch (e: IOException) {
            Log.e(TAG, "Error during CONNECT relay for $targetAddr:$targetPort", e)
        }
    }

    // ──────────────────────────────────────────────
    //  Command 0x02 — BIND
    // ──────────────────────────────────────────────

    /**
     * Handles a SOCKS5 BIND command.
     *
     * Opens an ephemeral server socket and sends two replies:
     * 1. **First reply**: Contains the bound address and port where the server is listening.
     * 2. **Second reply**: Sent after accepting an incoming connection, containing
     *    the connecting peer's address and port.
     *
     * After the second reply, data is bridged bidirectionally between the client
     * and the accepted connection.
     *
     * @param clientSocket The client socket.
     * @param clientOut    Client output stream.
     * @param targetAddr   Expected connecting peer address (informational).
     * @param targetPort   Expected connecting peer port (informational).
     */
    private fun handleBind(
        clientSocket: Socket,
        clientOut: OutputStream,
        targetAddr: InetAddress,
        targetPort: Int
    ) {
        var bindServer: ServerSocket? = null
        try {
            // Open an ephemeral server socket
            bindServer = ServerSocket(0)
            bindServer.soTimeout = BIND_ACCEPT_TIMEOUT_MS
            val bindAddr = clientSocket.localAddress
            val bindPort = bindServer.localPort

            val bindAddrType = if (bindAddr.address.size == 4) ADDR_TYPE_IPV4 else ADDR_TYPE_IPV6

            // First reply: inform client of the listening address and port
            sendReply(clientOut, REPLY_SUCCESS, bindAddrType, bindAddr, bindPort)
            Log.d(TAG, "BIND listening on $bindAddr:$bindPort for expected peer $targetAddr:$targetPort")

            // Accept one incoming connection
            val incomingSocket: Socket
            try {
                incomingSocket = bindServer.accept()
            } catch (e: SocketTimeoutException) {
                Log.w(TAG, "BIND accept timed out on port $bindPort")
                sendReply(clientOut, REPLY_GENERAL_FAILURE, bindAddrType, bindAddr, bindPort)
                return
            }

            incomingSocket.use { incoming ->
                val peerAddr = incoming.inetAddress
                val peerPort = incoming.port
                val peerAddrType = if (peerAddr.address.size == 4) ADDR_TYPE_IPV4 else ADDR_TYPE_IPV6

                // Second reply: inform client of the accepted connection
                sendReply(clientOut, REPLY_SUCCESS, peerAddrType, peerAddr, peerPort)
                Log.d(TAG, "BIND accepted connection from $peerAddr:$peerPort")

                // Bridge data between client and the incoming connection
                bridgeStreams(clientSocket, incoming)
            }
        } catch (e: IOException) {
            Log.e(TAG, "Error during BIND", e)
            try {
                sendReply(clientOut, REPLY_GENERAL_FAILURE, ADDR_TYPE_IPV4, InetAddress.getLoopbackAddress(), 0)
            } catch (ignored: IOException) {
            }
        } finally {
            try {
                bindServer?.close()
            } catch (ignored: IOException) {
            }
        }
    }

    // ──────────────────────────────────────────────
    //  Command 0x03 — UDP ASSOCIATE
    // ──────────────────────────────────────────────

    /**
     * Handles a SOCKS5 UDP ASSOCIATE command.
     *
     * Opens a [DatagramSocket] and replies with its address and port.
     * Then enters a relay loop:
     * - **Client → Remote**: Strips the SOCKS5 UDP request header and forwards the payload.
     * - **Remote → Client**: Prepends a SOCKS5 UDP response header and relays to the client.
     *
     * The relay loop continues as long as the TCP control connection is alive.
     *
     * UDP Header format (RFC 1928 §7):
     * ```
     * +----+------+------+----------+----------+----------+
     * |RSV | FRAG | ATYP | DST.ADDR | DST.PORT |   DATA   |
     * +----+------+------+----------+----------+----------+
     * | 2  |  1   |  1   | Variable |    2     | Variable |
     * +----+------+------+----------+----------+----------+
     * ```
     *
     * @param clientSocket The client TCP socket (control connection).
     * @param clientIn     Client input stream (for detecting TCP close).
     * @param clientOut    Client output stream (for sending the reply).
     */
    private fun handleUdpAssociate(
        clientSocket: Socket,
        clientIn: InputStream,
        clientOut: OutputStream
    ) {
        var udpSocket: DatagramSocket? = null
        try {
            udpSocket = DatagramSocket()
            val udpAddr = clientSocket.localAddress
            val udpPort = udpSocket.localPort
            val addrType = if (udpAddr.address.size == 4) ADDR_TYPE_IPV4 else ADDR_TYPE_IPV6

            // Send reply with the UDP relay address and port
            sendReply(clientOut, REPLY_SUCCESS, addrType, udpAddr, udpPort)
            Log.d(TAG, "UDP ASSOCIATE relay on $udpAddr:$udpPort")

            // Track the client's UDP endpoint (learned from first packet)
            var clientUdpAddress: InetAddress? = null
            var clientUdpPort = 0

            // Monitor the TCP control connection in a separate thread
            val tcpAlive = AtomicBoolean(true)
            val udpSocketRef = udpSocket

            threadPool?.execute {
                try {
                    // Block until the TCP connection drops
                    while (tcpAlive.get()) {
                        val b = clientIn.read()
                        if (b == -1) break
                    }
                } catch (_: IOException) {
                    // TCP connection closed
                } finally {
                    tcpAlive.set(false)
                    try {
                        udpSocketRef.close()
                    } catch (_: IOException) {
                    }
                    Log.d(TAG, "UDP ASSOCIATE: TCP control connection closed")
                }
            }

            // Set a timeout so we can periodically check if TCP is still alive
            udpSocket.soTimeout = 1000

            val buffer = ByteArray(UDP_BUFFER_SIZE)

            while (tcpAlive.get() && !udpSocket.isClosed) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    udpSocket.receive(packet)

                    val data = packet.data
                    val length = packet.length

                    if (clientUdpAddress != null &&
                        packet.address == clientUdpAddress &&
                        packet.port == clientUdpPort
                    ) {
                        // Client → Remote: strip SOCKS5 UDP header and forward
                        relayClientToRemote(udpSocket, data, length)
                    } else if (clientUdpAddress == null) {
                        // First packet from client — learn client UDP endpoint
                        clientUdpAddress = packet.address
                        clientUdpPort = packet.port
                        Log.d(TAG, "UDP ASSOCIATE: learned client endpoint $clientUdpAddress:$clientUdpPort")
                        relayClientToRemote(udpSocket, data, length)
                    } else {
                        // Remote → Client: prepend SOCKS5 UDP header and relay
                        relayRemoteToClient(
                            udpSocket, data, length,
                            packet.address, packet.port,
                            clientUdpAddress, clientUdpPort
                        )
                    }
                } catch (_: SocketTimeoutException) {
                    // Timeout is expected; loop back to check tcpAlive
                } catch (e: SocketException) {
                    if (tcpAlive.get()) {
                        Log.e(TAG, "UDP socket error", e)
                    }
                    break
                }
            }

            Log.d(TAG, "UDP ASSOCIATE relay loop ended")

        } catch (e: IOException) {
            Log.e(TAG, "Error during UDP ASSOCIATE", e)
            try {
                sendReply(clientOut, REPLY_GENERAL_FAILURE, ADDR_TYPE_IPV4, InetAddress.getLoopbackAddress(), 0)
            } catch (ignored: IOException) {
            }
        } finally {
            try {
                udpSocket?.close()
            } catch (ignored: IOException) {
            }
        }
    }

    /**
     * Strips the SOCKS5 UDP header from a client datagram and forwards the
     * payload to the target address specified in the header.
     *
     * @param udpSocket The relay UDP socket.
     * @param data      Raw datagram bytes including SOCKS5 UDP header.
     * @param length    Total length of the datagram.
     */
    private fun relayClientToRemote(udpSocket: DatagramSocket, data: ByteArray, length: Int) {
        try {
            // Parse SOCKS5 UDP header
            // Bytes 0-1: RSV (reserved, must be 0x0000)
            // Byte 2: FRAG (fragment number)
            val frag = data[2].toInt() and 0xFF
            if (frag != 0) {
                Log.w(TAG, "UDP fragmentation not supported, dropping packet (frag=$frag)")
                return
            }

            // Byte 3: ATYP (address type)
            val addrType = data[3]
            var offset = 4

            val targetAddr: InetAddress
            when (addrType) {
                ADDR_TYPE_IPV4 -> {
                    val addrBytes = data.copyOfRange(offset, offset + 4)
                    targetAddr = InetAddress.getByAddress(addrBytes)
                    offset += 4
                }

                ADDR_TYPE_DOMAIN -> {
                    val domainLen = data[offset].toInt() and 0xFF
                    offset += 1
                    val domain = String(data, offset, domainLen, Charsets.US_ASCII)
                    targetAddr = InetAddress.getByName(domain)
                    offset += domainLen
                }

                ADDR_TYPE_IPV6 -> {
                    val addrBytes = data.copyOfRange(offset, offset + 16)
                    targetAddr = InetAddress.getByAddress(addrBytes)
                    offset += 16
                }

                else -> {
                    Log.w(TAG, "UDP relay: unsupported address type ${addrType.toInt() and 0xFF}")
                    return
                }
            }

            // Read port (2 bytes big-endian)
            val portHi = data[offset].toInt() and 0xFF
            val portLo = data[offset + 1].toInt() and 0xFF
            val targetPort = (portHi shl 8) or portLo
            offset += 2

            // Forward the payload
            val payloadLength = length - offset
            if (payloadLength > 0) {
                val outPacket = DatagramPacket(data, offset, payloadLength, targetAddr, targetPort)
                udpSocket.send(outPacket)
                Log.v(TAG, "UDP relay: client → $targetAddr:$targetPort ($payloadLength bytes)")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error relaying client UDP to remote", e)
        }
    }

    /**
     * Prepends a SOCKS5 UDP header to a remote datagram and sends it
     * to the client's UDP endpoint.
     *
     * @param udpSocket      The relay UDP socket.
     * @param data           Raw payload bytes from the remote host.
     * @param length         Length of the payload.
     * @param remoteAddr     Address of the remote sender.
     * @param remotePort     Port of the remote sender.
     * @param clientAddr     Client's UDP address.
     * @param clientPort     Client's UDP port.
     */
    private fun relayRemoteToClient(
        udpSocket: DatagramSocket,
        data: ByteArray,
        length: Int,
        remoteAddr: InetAddress,
        remotePort: Int,
        clientAddr: InetAddress,
        clientPort: Int
    ) {
        try {
            val addrBytes = remoteAddr.address
            val addrType = if (addrBytes.size == 4) ADDR_TYPE_IPV4 else ADDR_TYPE_IPV6

            // Build SOCKS5 UDP header: [RSV(2), FRAG(1), ATYP(1), ADDR(4|16), PORT(2)]
            val headerSize = 2 + 1 + 1 + addrBytes.size + 2
            val response = ByteArray(headerSize + length)

            // RSV: 0x0000
            response[0] = 0x00
            response[1] = 0x00
            // FRAG: 0x00 (no fragmentation)
            response[2] = 0x00
            // ATYP
            response[3] = addrType

            // Address
            System.arraycopy(addrBytes, 0, response, 4, addrBytes.size)

            // Port (big-endian)
            val portOffset = 4 + addrBytes.size
            response[portOffset] = ((remotePort shr 8) and 0xFF).toByte()
            response[portOffset + 1] = (remotePort and 0xFF).toByte()

            // Payload
            System.arraycopy(data, 0, response, headerSize, length)

            val outPacket = DatagramPacket(response, response.size, clientAddr, clientPort)
            udpSocket.send(outPacket)
            Log.v(TAG, "UDP relay: $remoteAddr:$remotePort → client ($length bytes)")
        } catch (e: Exception) {
            Log.e(TAG, "Error relaying remote UDP to client", e)
        }
    }

    // ──────────────────────────────────────────────
    //  Reply Builder
    // ──────────────────────────────────────────────

    /**
     * Sends a SOCKS5 reply to the client.
     *
     * Reply format:
     * ```
     * +----+-----+-------+------+----------+----------+
     * |VER | REP |  RSV  | ATYP | BND.ADDR | BND.PORT |
     * +----+-----+-------+------+----------+----------+
     * | 1  |  1  | X'00' |  1   | Variable |    2     |
     * +----+-----+-------+------+----------+----------+
     * ```
     *
     * @param output    Client output stream.
     * @param replyCode SOCKS5 reply code (0x00 = success, etc.).
     * @param addrType  Address type of the bound address.
     * @param bindAddr  The bound address to include in the reply.
     * @param bindPort  The bound port to include in the reply.
     */
    private fun sendReply(
        output: OutputStream,
        replyCode: Byte,
        addrType: Byte,
        bindAddr: InetAddress,
        bindPort: Int
    ) {
        val addrBytes = bindAddr.address
        // Total: VER(1) + REP(1) + RSV(1) + ATYP(1) + ADDR(4|16) + PORT(2)
        val reply = ByteArray(4 + addrBytes.size + 2)

        reply[0] = SOCKS_VERSION         // VER
        reply[1] = replyCode             // REP
        reply[2] = 0x00                  // RSV
        reply[3] = addrType              // ATYP

        // BND.ADDR
        System.arraycopy(addrBytes, 0, reply, 4, addrBytes.size)

        // BND.PORT (big-endian)
        val portOffset = 4 + addrBytes.size
        reply[portOffset] = ((bindPort shr 8) and 0xFF).toByte()
        reply[portOffset + 1] = (bindPort and 0xFF).toByte()

        output.write(reply)
        output.flush()
    }

    // ──────────────────────────────────────────────
    //  Stream Bridging
    // ──────────────────────────────────────────────

    /**
     * Bridges two sockets bidirectionally by copying data between their
     * input/output streams concurrently.
     *
     * Uses two threads: one for each direction of data flow. Returns when
     * either direction's stream closes or an error occurs.
     *
     * @param socket1 First socket (typically the client).
     * @param socket2 Second socket (typically the remote server).
     */
    private fun bridgeStreams(socket1: Socket, socket2: Socket) {
        val s1Name = socket1.remoteSocketAddress?.toString() ?: "socket1"
        val s2Name = socket2.remoteSocketAddress?.toString() ?: "socket2"

        // Direction 1: socket1 → socket2
        val relay1 = Thread({
            try {
                copyStream(socket1.getInputStream(), socket2.getOutputStream(), "$s1Name → $s2Name")
            } catch (_: IOException) {
            } finally {
                // When one direction ends, shut down both sockets to unblock the other
                quietlyShutdownOutput(socket2)
                quietlyShutdownOutput(socket1)
            }
        }, "Relay-$s1Name->$s2Name")

        // Direction 2: socket2 → socket1
        val relay2 = Thread({
            try {
                copyStream(socket2.getInputStream(), socket1.getOutputStream(), "$s2Name → $s1Name")
            } catch (_: IOException) {
            } finally {
                quietlyShutdownOutput(socket1)
                quietlyShutdownOutput(socket2)
            }
        }, "Relay-$s2Name->$s1Name")

        relay1.isDaemon = true
        relay2.isDaemon = true
        relay1.start()
        relay2.start()

        // Wait for both relay threads to complete
        try {
            relay1.join()
            relay2.join()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /**
     * Copies all data from an [InputStream] to an [OutputStream] using
     * an 8 KB buffer until EOF or an error occurs.
     *
     * @param input  Source stream.
     * @param output Destination stream.
     * @param label  Descriptive label for logging.
     */
    private fun copyStream(input: InputStream, output: OutputStream, label: String) {
        val buffer = ByteArray(BUFFER_SIZE)
        var totalBytes = 0L
        try {
            while (true) {
                val bytesRead = input.read(buffer)
                if (bytesRead == -1) break
                output.write(buffer, 0, bytesRead)
                output.flush()
                totalBytes += bytesRead
            }
        } catch (_: SocketException) {
            // Expected when the other side closes
        } catch (e: IOException) {
            Log.d(TAG, "Stream copy ended ($label): ${e.message}")
        }
        Log.d(TAG, "Stream relay complete ($label): $totalBytes bytes transferred")
    }

    /**
     * Shuts down the output side of a socket without throwing exceptions.
     *
     * @param socket The socket whose output to shut down.
     */
    private fun quietlyShutdownOutput(socket: Socket) {
        try {
            if (!socket.isOutputShutdown && !socket.isClosed) {
                socket.shutdownOutput()
            }
        } catch (_: IOException) {
            // Ignore — best-effort shutdown
        }
    }

    // ──────────────────────────────────────────────
    //  Utility
    // ──────────────────────────────────────────────

    /**
     * Reads exactly [buffer].size bytes from the given [InputStream],
     * blocking until all bytes are available or EOF is reached.
     *
     * @param input  The input stream to read from.
     * @param buffer The buffer to fill completely.
     * @throws IOException if EOF is reached before the buffer is full.
     */
    @Throws(IOException::class)
    private fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val bytesRead = input.read(buffer, offset, buffer.size - offset)
            if (bytesRead == -1) {
                throw IOException("Unexpected EOF: expected ${buffer.size} bytes, got $offset")
            }
            offset += bytesRead
        }
    }
}

package com.example.upipos.connectivity

import android.util.Log
import com.example.upipos.connectivity.sstp.PppOverTcpHandler
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.PushbackInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A multiplexed TCP proxy server that accepts connections on port 8282.
 * Sniffs the first byte to auto-route:
 * - **SOCKS5** (0x05) -> delegates to [Socks5Server]
 * - **PPP** (0x7E / '~') -> delegates to [PppOverTcpHandler]
 * - **HTTP/HTTPS** -> handled natively as standard HTTP forward proxy
 */
class LocalProxyServer(private val port: Int) {
    companion object {
        private const val TAG = "LocalProxyServer"
        private val blocklist = HashSet<String>()

        fun blockIp(ip: String) {
            blocklist.add(ip)
        }

        fun unblockIp(ip: String) {
            blocklist.remove(ip)
        }

        fun isBlocked(ip: String): Boolean {
            return blocklist.contains(ip)
        }
    }

    private var serverSocket: ServerSocket? = null
    private val threadPool = Executors.newCachedThreadPool()
    private val isRunning = AtomicBoolean(false)

    // Reference to Socks5Server logic to delegate SOCKS5 connections
    private val socks5Delegate = Socks5Server()

    fun start() {
        if (isRunning.getAndSet(true)) return
        threadPool.execute {
            try {
                serverSocket = ServerSocket(port)
                serverSocket?.reuseAddress = true
                Log.i(TAG, "Multiplexed proxy server started on port $port")
                while (isRunning.get()) {
                    val clientSocket = serverSocket?.accept() ?: break
                    val clientIp = clientSocket.inetAddress.hostAddress ?: ""

                    // IP Blocklist check
                    if (isBlocked(clientIp)) {
                        Log.w(TAG, "Blocked connection attempt from $clientIp")
                        try { clientSocket.close() } catch (_: Exception) {}
                        continue
                    }

                    threadPool.execute {
                        try {
                            handleMultiplexedClient(clientSocket)
                        } catch (e: Exception) {
                            Log.e(TAG, "Error handling client $clientIp: ${e.message}")
                        }
                    }
                }
            } catch (e: Exception) {
                if (isRunning.get()) {
                    Log.e(TAG, "Error in accept loop: ${e.message}")
                }
            }
        }
    }

    fun stop() {
        if (!isRunning.getAndSet(false)) return
        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        serverSocket = null
        threadPool.shutdownNow()
        Log.i(TAG, "Multiplexed proxy server stopped")
    }

    private fun handleMultiplexedClient(clientSocket: Socket) {
        val rawIn = clientSocket.getInputStream()
        val pushbackIn = PushbackInputStream(rawIn, 1)

        // Sniff the first byte
        val firstByte = pushbackIn.read()
        if (firstByte == -1) {
            try { clientSocket.close() } catch (_: Exception) {}
            return
        }

        // Push it back so protocol parser sees the complete payload
        pushbackIn.unread(firstByte)

        // Wrap the socket with the PushbackInputStream delegate
        val multiplexedSocket = MultiplexedSocket(clientSocket, pushbackIn)

        when (firstByte) {
            0x05 -> {
                // Protocol: SOCKS5
                Log.v(TAG, "Multiplexed: SOCKS5 request from ${clientSocket.remoteSocketAddress}")
                socks5Delegate.handleClient(multiplexedSocket)
            }
            0x7E -> {
                // Protocol: PPP over TCP
                Log.v(TAG, "Multiplexed: PPP over TCP request from ${clientSocket.remoteSocketAddress}")
                PppOverTcpHandler(multiplexedSocket).run()
            }
            else -> {
                // Protocol: HTTP/HTTPS
                Log.v(TAG, "Multiplexed: HTTP proxy request from ${clientSocket.remoteSocketAddress}")
                handleHttpClient(multiplexedSocket)
            }
        }
    }

    private fun handleHttpClient(clientSocket: Socket) {
        try {
            val clientIn = clientSocket.getInputStream()
            val clientOut = clientSocket.getOutputStream()

            val headers = ArrayList<String>()
            var char: Int
            while (true) {
                val lineBuilder = StringBuilder()
                while (clientIn.read().also { char = it } != -1) {
                    if (char == '\n'.code) break
                    if (char != '\r'.code) {
                        lineBuilder.append(char.toChar())
                    }
                }
                val line = lineBuilder.toString()
                if (line.isEmpty()) break
                headers.add(line)
            }

            if (headers.isEmpty()) {
                clientSocket.close()
                return
            }

            val requestLine = headers[0]
            Log.d(TAG, "HTTP Request: $requestLine")
            val tokens = requestLine.split(" ")
            if (tokens.size < 2) {
                clientSocket.close()
                return
            }

            val method = tokens[0]
            val url = tokens[1]

            val host: String
            val port: Int

            if (method.equals("CONNECT", ignoreCase = true)) {
                val hostPort = url.split(":")
                host = hostPort[0]
                port = if (hostPort.size > 1) hostPort[1].toInt() else 443
            } else {
                var cleanUrl = url
                if (url.startsWith("http://", ignoreCase = true)) {
                    cleanUrl = url.substring(7)
                }
                val slashIdx = cleanUrl.indexOf('/')
                val hostPortStr = if (slashIdx != -1) cleanUrl.substring(0, slashIdx) else cleanUrl
                val hostPort = hostPortStr.split(":")
                host = hostPort[0]
                port = if (hostPort.size > 1) hostPort[1].toInt() else 80
            }

            // Use bound cellular network if available for outgoing connections
            val remoteSocket = if (ProxyService.boundNetwork != null) {
                val sf = ProxyService.boundNetwork!!.socketFactory
                sf.createSocket(host, port)
            } else {
                Socket(host, port)
            }
            val remoteIn = remoteSocket.getInputStream()
            val remoteOut = remoteSocket.getOutputStream()

            if (method.equals("CONNECT", ignoreCase = true)) {
                clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.UTF_8))
                clientOut.flush()
            } else {
                remoteOut.write("$requestLine\r\n".toByteArray(Charsets.UTF_8))
                for (i in 1 until headers.size) {
                    remoteOut.write("${headers[i]}\r\n".toByteArray(Charsets.UTF_8))
                }
                remoteOut.write("\r\n".toByteArray(Charsets.UTF_8))
                remoteOut.flush()
            }

            val clientToRemote = threadPool.submit {
                bridgeStreams(clientIn, remoteOut)
            }
            val remoteToClient = threadPool.submit {
                bridgeStreams(remoteIn, clientOut)
            }

            try {
                clientToRemote.get()
                remoteToClient.get()
            } catch (_: Exception) {
            } finally {
                try { remoteSocket.close() } catch (_: Exception) {}
            }

        } catch (e: Exception) {
            Log.d(TAG, "Client forwarding error: ${e.message}")
        } finally {
            try { clientSocket.close() } catch (_: Exception) {}
        }
    }

    private fun bridgeStreams(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(8192)
        try {
            var bytesRead: Int
            while (input.read(buffer).also { bytesRead = it } != -1) {
                output.write(buffer, 0, bytesRead)
                output.flush()
            }
        } catch (_: Exception) {}
    }
}

/**
 * Socket delegate wrapper overriding input/output streams for protocol sniffing.
 */
class MultiplexedSocket(
    private val delegate: Socket,
    private val pushbackIn: InputStream
) : Socket() {
    override fun getInputStream(): InputStream = pushbackIn
    override fun getOutputStream(): OutputStream = delegate.getOutputStream()
    override fun close() = delegate.close()
    override fun isClosed(): Boolean = delegate.isClosed
    override fun isConnected(): Boolean = delegate.isConnected
    override fun getRemoteSocketAddress(): SocketAddress? = delegate.remoteSocketAddress
    override fun getLocalAddress(): InetAddress = delegate.localAddress
    override fun getLocalPort(): Int = delegate.localPort
    override fun getPort(): Int = delegate.port
    override fun getKeepAlive(): Boolean = delegate.keepAlive
    override fun setKeepAlive(keepAlive: Boolean) { delegate.keepAlive = keepAlive }
    override fun getSoTimeout(): Int = delegate.soTimeout
    override fun setSoTimeout(timeout: Int) { delegate.soTimeout = timeout }
    override fun getTcpNoDelay(): Boolean = delegate.tcpNoDelay
    override fun setTcpNoDelay(on: Boolean) { delegate.tcpNoDelay = on }
}

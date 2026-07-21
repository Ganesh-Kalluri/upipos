package com.example.upipos.connectivity.sstp

import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.SocketException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Calendar
import java.util.Date
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.security.auth.x500.X500Principal

/**
 * SSTP VPN Server for Windows client compatibility.
 *
 * Listens on port 8383 with a TLSv1.2 [SSLServerSocket] backed by a
 * programmatically-generated self-signed RSA 2048-bit certificate.
 * Each accepted [SSLSocket] connection is wrapped in a [PppOverSstpHandler]
 * thread that performs the SSTP handshake and PPP negotiation.
 *
 * A PKCS#12 certificate export is available via [getCertificateBase64] for
 * distribution to Windows clients that need to trust this server.
 *
 * Ported from NetShare's `d2/k.java`.
 *
 * Usage:
 * ```kotlin
 * val server = SstpVpnServer()
 * server.start()
 * // …
 * server.stop()
 * ```
 */
class SstpVpnServer(private val port: Int = DEFAULT_PORT) {

    companion object {
        private const val TAG = "SstpVpnServer"
        private const val DEFAULT_PORT = 8383
        private const val KEY_ALGORITHM = "RSA"
        private const val KEY_SIZE = 2048
        private const val CERT_CN = "CN=SstpVpnServer, O=UpiPos, L=Local"
        private const val KEYSTORE_TYPE = "PKCS12"
        private const val KEYSTORE_ALIAS = "sstp-server"
        private const val KEYSTORE_PASSWORD = "sstpserver"
        private const val TLS_PROTOCOL = "TLSv1.2"
        private const val CERT_VALIDITY_YEARS = 10
    }

    // --- State ---

    private val running = AtomicBoolean(false)
    private var sslServerSocket: SSLServerSocket? = null
    private var acceptThread: Thread? = null
    private var threadPool: ExecutorService? = null
    private val activeHandlers = CopyOnWriteArrayList<PppOverSstpHandler>()

    /** The generated KeyStore containing the self-signed certificate. */
    private lateinit var keyStore: KeyStore

    /** Pre-computed Base64-encoded PKCS#12 bytes for client distribution. */
    private var certificateBase64: String? = null

    // ──────────────────────────────────────────────
    //  Public API
    // ──────────────────────────────────────────────

    /**
     * Starts the SSTP VPN server.
     *
     * Generates a self-signed certificate, initialises the TLSv1.2
     * [SSLServerSocket] on port [port], and begins accepting connections.
     * Each accepted connection is dispatched to a [PppOverSstpHandler] thread.
     */
    fun start() {
        if (running.getAndSet(true)) {
            Log.w(TAG, "Server already running on port $port")
            return
        }

        try {
            // 1. Generate self-signed certificate
            generateSelfSignedCertificate()

            // 2. Build SSLContext
            val sslContext = createSslContext()

            // 3. Create SSLServerSocket
            val serverSocket = sslContext.serverSocketFactory
                .createServerSocket(port) as SSLServerSocket
            serverSocket.enabledProtocols = arrayOf(TLS_PROTOCOL)
            serverSocket.needClientAuth = false
            serverSocket.wantClientAuth = false
            sslServerSocket = serverSocket

            // 4. Create thread pool for handlers
            val pool = Executors.newCachedThreadPool { runnable ->
                Thread(runnable, "SSTP-Worker").apply { isDaemon = true }
            }
            threadPool = pool

            // 5. Start accept loop
            acceptThread = Thread({
                Log.i(TAG, "SSTP VPN server started on port $port")
                acceptLoop(serverSocket, pool)
            }, "SSTP-Accept").apply {
                isDaemon = true
                start()
            }

            Log.i(TAG, "SSTP VPN server initialised (port=$port, TLS=$TLS_PROTOCOL)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start SSTP VPN server", e)
            running.set(false)
        }
    }

    /**
     * Stops the SSTP VPN server.
     *
     * Closes the listening socket, terminates all active [PppOverSstpHandler]
     * sessions, and shuts down the worker thread pool.
     */
    fun stop() {
        if (!running.getAndSet(false)) {
            Log.w(TAG, "Server is not running")
            return
        }

        // Close server socket to unblock accept()
        try {
            sslServerSocket?.close()
        } catch (e: Exception) {
            Log.e(TAG, "Error closing SSL server socket", e)
        }
        sslServerSocket = null

        // Stop all active PPP handlers
        activeHandlers.forEach { handler ->
            try {
                handler.shutdown()
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping handler: ${e.message}")
            }
        }
        activeHandlers.clear()

        // Shutdown thread pool
        threadPool?.shutdownNow()
        threadPool = null

        acceptThread?.interrupt()
        acceptThread = null

        Log.i(TAG, "SSTP VPN server stopped")
    }

    /**
     * Returns the self-signed server certificate as Base64-encoded PKCS#12 bytes.
     *
     * Windows clients can import this certificate to trust the server.
     * Returns `null` if the server has not been started yet.
     */
    fun getCertificateBase64(): String? = certificateBase64

    /**
     * Returns `true` if the server is currently running and accepting connections.
     */
    fun isRunning(): Boolean = running.get()

    /**
     * Returns the number of currently active SSTP client sessions.
     */
    fun getActiveSessionCount(): Int = activeHandlers.size

    // ──────────────────────────────────────────────
    //  Accept Loop
    // ──────────────────────────────────────────────

    /**
     * Runs the connection accept loop. Each accepted [SSLSocket] is handed
     * to a new [PppOverSstpHandler] thread for SSTP+PPP processing.
     */
    private fun acceptLoop(serverSocket: SSLServerSocket, pool: ExecutorService) {
        while (running.get()) {
            try {
                val clientSocket = serverSocket.accept() as SSLSocket
                clientSocket.soTimeout = 60_000 // 60s read timeout

                Log.d(TAG, "Accepted SSTP connection from ${clientSocket.remoteSocketAddress}")

                val handler = PppOverSstpHandler(clientSocket) {
                    // Cleanup callback when handler finishes
                    activeHandlers.remove(it)
                    Log.d(TAG, "Handler removed, active sessions: ${activeHandlers.size}")
                }
                activeHandlers.add(handler)

                pool.execute(handler)
            } catch (e: SocketException) {
                if (running.get()) {
                    Log.e(TAG, "Error accepting SSTP connection", e)
                }
                // If not running, socket was closed intentionally via stop()
            } catch (e: Exception) {
                if (running.get()) {
                    Log.e(TAG, "Unexpected error in accept loop", e)
                }
            }
        }
        Log.i(TAG, "Accept loop exited")
    }

    // ──────────────────────────────────────────────
    //  TLS Certificate Generation
    // ──────────────────────────────────────────────

    /**
     * Generates a self-signed RSA 2048-bit X.509 certificate programmatically.
     *
     * Uses Android's [KeyPairGenerator] and manually constructs a minimal
     * DER-encoded self-signed certificate. The certificate and private key
     * are stored in a PKCS#12 [KeyStore] for use by the [SSLContext].
     *
     * A Base64-encoded PKCS#12 export is also computed for client distribution.
     */
    private fun generateSelfSignedCertificate() {
        Log.d(TAG, "Generating self-signed RSA $KEY_SIZE-bit certificate…")

        // Generate RSA key pair
        val keyPairGenerator = KeyPairGenerator.getInstance(KEY_ALGORITHM)
        keyPairGenerator.initialize(KEY_SIZE, SecureRandom())
        val keyPair = keyPairGenerator.generateKeyPair()

        // Determine validity period
        val notBefore = Date()
        val calendar = Calendar.getInstance()
        calendar.time = notBefore
        calendar.add(Calendar.YEAR, CERT_VALIDITY_YEARS)
        val notAfter = calendar.time

        // Build self-signed X.509 certificate using Bouncy Castle–free DER approach
        val cert = createSelfSignedCertDer(
            keyPair = keyPair,
            subjectDn = CERT_CN,
            notBefore = notBefore,
            notAfter = notAfter
        )

        // Store in PKCS#12 KeyStore
        keyStore = KeyStore.getInstance(KEYSTORE_TYPE)
        keyStore.load(null, KEYSTORE_PASSWORD.toCharArray())
        keyStore.setKeyEntry(
            KEYSTORE_ALIAS,
            keyPair.private,
            KEYSTORE_PASSWORD.toCharArray(),
            arrayOf(cert)
        )

        // Export PKCS#12 for client distribution
        val pkcs12Bytes = ByteArrayOutputStream().use { baos ->
            keyStore.store(baos, KEYSTORE_PASSWORD.toCharArray())
            baos.toByteArray()
        }
        certificateBase64 = Base64.encodeToString(pkcs12Bytes, Base64.NO_WRAP)

        Log.i(TAG, "Self-signed certificate generated (serial=${cert.serialNumber}, " +
                "validity=${cert.notBefore}..${cert.notAfter})")
    }

    /**
     * Creates a self-signed X.509 certificate by using the platform's
     * `android.security` or a manual DER-based approach.
     *
     * This method uses [java.security.cert.CertificateFactory] to parse a
     * DER-encoded certificate that we sign ourselves with the private key.
     */
    @Suppress("DEPRECATION")
    private fun createSelfSignedCertDer(
        keyPair: java.security.KeyPair,
        subjectDn: String,
        notBefore: Date,
        notAfter: Date
    ): X509Certificate {
        // Use Android's deprecated but functional KeyPairGeneratorSpec approach
        // or fall back to manual X509 generation via the V1 signing method.
        //
        // For maximum compatibility without BouncyCastle, we use the internal
        // sun.security.x509 classes available on Android's ART runtime.
        val serialNumber = BigInteger(64, SecureRandom())
        val principal = X500Principal(subjectDn)

        // Use the hidden but available Android platform classes
        val certGenClass = Class.forName("android.security.keystore.AndroidKeyStoreProvider")
            .classLoader!!
            .let {
                try {
                    // Try the standard approach using sun.security.x509
                    Class.forName("sun.security.x509.X509CertImpl")
                } catch (_: ClassNotFoundException) {
                    null
                }
            }

        // Fallback: use Conscrypt/platform certificate builder
        return buildSelfSignedCertificate(keyPair, principal, serialNumber, notBefore, notAfter)
    }

    /**
     * Builds a self-signed X.509 certificate using platform-internal APIs.
     *
     * On Android, the `com.android.org.conscrypt` or `com.android.org.bouncycastle`
     * packages provide the necessary X.509 certificate generation capabilities
     * without requiring external dependencies.
     */
    private fun buildSelfSignedCertificate(
        keyPair: java.security.KeyPair,
        subject: X500Principal,
        serial: BigInteger,
        notBefore: Date,
        notAfter: Date
    ): X509Certificate {
        try {
            // Attempt using sun.security.x509 (available on most Android runtimes)
            val x509InfoClass = Class.forName("sun.security.x509.X509CertInfo")
            val certInfoInstance = x509InfoClass.getDeclaredConstructor().newInstance()

            // Set validity
            val certValidityClass = Class.forName("sun.security.x509.CertificateValidity")
            val validity = certValidityClass
                .getDeclaredConstructor(Date::class.java, Date::class.java)
                .newInstance(notBefore, notAfter)

            // Set serial number
            val certSerialClass = Class.forName("sun.security.x509.CertificateSerialNumber")
            val serialNum = certSerialClass
                .getDeclaredConstructor(BigInteger::class.java)
                .newInstance(serial)

            // Set subject and issuer (self-signed → same)
            val x500NameClass = Class.forName("sun.security.x509.X500Name")
            val x500Name = x500NameClass
                .getDeclaredConstructor(String::class.java)
                .newInstance(subject.name)

            // Set algorithm
            val algIdClass = Class.forName("sun.security.x509.AlgorithmId")
            val algId = algIdClass
                .getDeclaredMethod("get", String::class.java)
                .invoke(null, "SHA256withRSA")

            val certAlgClass = Class.forName("sun.security.x509.CertificateAlgorithmId")
            val certAlg = certAlgClass
                .getDeclaredConstructor(algIdClass)
                .newInstance(algId)

            // Set public key
            val certKeyClass = Class.forName("sun.security.x509.CertificateX509Key")
            val certKey = certKeyClass
                .getDeclaredConstructor(java.security.PublicKey::class.java)
                .newInstance(keyPair.public)

            // Set version
            val certVersionClass = Class.forName("sun.security.x509.CertificateVersion")
            val certVersion = certVersionClass
                .getDeclaredConstructor(Int::class.java)
                .newInstance(2) // V3

            // Populate cert info
            val setMethod = x509InfoClass.getDeclaredMethod("set", String::class.java, Any::class.java)
            setMethod.invoke(certInfoInstance, "validity", validity)
            setMethod.invoke(certInfoInstance, "serialNumber", serialNum)
            setMethod.invoke(certInfoInstance, "subject", x500Name)
            setMethod.invoke(certInfoInstance, "issuer", x500Name)
            setMethod.invoke(certInfoInstance, "algorithmID", certAlg)
            setMethod.invoke(certInfoInstance, "key", certKey)
            setMethod.invoke(certInfoInstance, "version", certVersion)

            // Create and sign the certificate
            val x509CertImplClass = Class.forName("sun.security.x509.X509CertImpl")
            val certImpl = x509CertImplClass
                .getDeclaredConstructor(x509InfoClass)
                .newInstance(certInfoInstance)

            val signMethod = x509CertImplClass.getDeclaredMethod(
                "sign",
                java.security.PrivateKey::class.java,
                String::class.java
            )
            signMethod.invoke(certImpl, keyPair.private, "SHA256withRSA")

            Log.d(TAG, "Certificate generated via sun.security.x509")
            return certImpl as X509Certificate

        } catch (e: Exception) {
            Log.w(TAG, "sun.security.x509 not available, using legacy approach: ${e.message}")
            return createCertificateLegacy(keyPair, subject, serial, notBefore, notAfter)
        }
    }

    /**
     * Legacy fallback certificate generation using raw DER encoding.
     *
     * This manually constructs a minimal self-signed X.509v3 certificate
     * in DER format and parses it using [java.security.cert.CertificateFactory].
     */
    private fun createCertificateLegacy(
        keyPair: java.security.KeyPair,
        subject: X500Principal,
        serial: BigInteger,
        notBefore: Date,
        notAfter: Date
    ): X509Certificate {
        // Sign the TBSCertificate manually
        val tbsCert = buildTbsCertificateDer(
            subject.encoded,
            serial,
            notBefore,
            notAfter,
            keyPair.public.encoded
        )

        val signature = java.security.Signature.getInstance("SHA256withRSA")
        signature.initSign(keyPair.private)
        signature.update(tbsCert)
        val signatureBytes = signature.sign()

        // Build the full certificate DER
        val sha256WithRsaOid = byteArrayOf(
            0x30, 0x0D, 0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(),
            0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B, 0x05, 0x00
        )

        val sigBitString = buildDerBitString(signatureBytes)
        val certSequence = buildDerSequence(tbsCert + sha256WithRsaOid + sigBitString)

        val certFactory = java.security.cert.CertificateFactory.getInstance("X.509")
        return certFactory.generateCertificate(certSequence.inputStream()) as X509Certificate
    }

    /**
     * Builds a minimal DER-encoded TBSCertificate structure.
     */
    private fun buildTbsCertificateDer(
        subjectDer: ByteArray,
        serial: BigInteger,
        notBefore: Date,
        notAfter: Date,
        publicKeyDer: ByteArray
    ): ByteArray {
        val baos = ByteArrayOutputStream()

        // Version: v3 (explicit tag [0])
        val version = byteArrayOf(0xA0.toByte(), 0x03, 0x02, 0x01, 0x02)
        baos.write(version)

        // Serial number
        val serialBytes = serial.toByteArray()
        baos.write(buildDerInteger(serialBytes))

        // Signature algorithm: SHA256withRSA
        val sha256WithRsaOid = byteArrayOf(
            0x30, 0x0D, 0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(),
            0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B, 0x05, 0x00
        )
        baos.write(sha256WithRsaOid)

        // Issuer (same as subject for self-signed)
        baos.write(subjectDer)

        // Validity
        baos.write(buildDerValidity(notBefore, notAfter))

        // Subject
        baos.write(subjectDer)

        // Subject Public Key Info
        baos.write(publicKeyDer)

        return buildDerSequence(baos.toByteArray())
    }

    /** Encodes a DER INTEGER from raw bytes. */
    private fun buildDerInteger(value: ByteArray): ByteArray {
        return byteArrayOf(0x02, value.size.toByte()) + value
    }

    /** Encodes a DER BIT STRING from raw bytes. */
    private fun buildDerBitString(value: ByteArray): ByteArray {
        val content = byteArrayOf(0x00) + value  // 0 unused bits
        return byteArrayOf(0x03) + encodeDerLength(content.size) + content
    }

    /** Wraps content in a DER SEQUENCE. */
    private fun buildDerSequence(content: ByteArray): ByteArray {
        return byteArrayOf(0x30) + encodeDerLength(content.size) + content
    }

    /** Encodes DER validity (notBefore, notAfter as UTCTime). */
    @Suppress("SimpleDateFormat")
    private fun buildDerValidity(notBefore: Date, notAfter: Date): ByteArray {
        val fmt = java.text.SimpleDateFormat("yyMMddHHmmss'Z'")
        fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")

        val beforeBytes = fmt.format(notBefore).toByteArray(Charsets.US_ASCII)
        val afterBytes = fmt.format(notAfter).toByteArray(Charsets.US_ASCII)

        val beforeDer = byteArrayOf(0x17, beforeBytes.size.toByte()) + beforeBytes
        val afterDer = byteArrayOf(0x17, afterBytes.size.toByte()) + afterBytes

        return buildDerSequence(beforeDer + afterDer)
    }

    /** Encodes a DER length value (supports both short and long forms). */
    private fun encodeDerLength(length: Int): ByteArray {
        return when {
            length < 0x80 -> byteArrayOf(length.toByte())
            length < 0x100 -> byteArrayOf(0x81.toByte(), length.toByte())
            else -> byteArrayOf(
                0x82.toByte(),
                ((length shr 8) and 0xFF).toByte(),
                (length and 0xFF).toByte()
            )
        }
    }

    /**
     * Creates an [SSLContext] initialised with the server's self-signed certificate.
     */
    private fun createSslContext(): SSLContext {
        val keyManagerFactory = KeyManagerFactory.getInstance(
            KeyManagerFactory.getDefaultAlgorithm()
        )
        keyManagerFactory.init(keyStore, KEYSTORE_PASSWORD.toCharArray())

        val sslContext = SSLContext.getInstance(TLS_PROTOCOL)
        sslContext.init(keyManagerFactory.keyManagers, null, SecureRandom())

        return sslContext
    }
}

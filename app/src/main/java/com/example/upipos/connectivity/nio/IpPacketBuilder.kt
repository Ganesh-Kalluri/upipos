package com.example.upipos.connectivity.nio

import java.net.InetAddress
import java.nio.ByteBuffer

/**
 * Utility object for constructing raw IPv4/TCP/UDP packets and computing
 * RFC-compliant checksums. Used by [NioRouter] for user-space NAT.
 */
object IpPacketBuilder {

    // IP Protocol Numbers
    const val PROTO_TCP = 6
    const val PROTO_UDP = 17

    // TCP Flag Bits
    const val TCP_FIN = 0x01
    const val TCP_SYN = 0x02
    const val TCP_RST = 0x04
    const val TCP_PSH = 0x08
    const val TCP_ACK = 0x10

    // Header sizes
    const val IP_HEADER_SIZE = 20
    const val TCP_HEADER_SIZE = 20
    const val UDP_HEADER_SIZE = 8

    /**
     * Convert an [InetAddress] to a 32-bit integer (network byte order).
     */
    fun ipToInt(addr: InetAddress): Int {
        val bytes = addr.address
        return ((bytes[0].toInt() and 0xFF) shl 24) or
               ((bytes[1].toInt() and 0xFF) shl 16) or
               ((bytes[2].toInt() and 0xFF) shl 8) or
               (bytes[3].toInt() and 0xFF)
    }

    /**
     * Convert a 32-bit integer IP to a dotted-decimal string "A.B.C.D".
     */
    fun intToIpString(ip: Int): String {
        return "${(ip shr 24) and 0xFF}.${(ip shr 16) and 0xFF}.${(ip shr 8) and 0xFF}.${ip and 0xFF}"
    }

    /**
     * Build a complete TCP packet (IP header + TCP header + optional payload).
     *
     * @param srcIp Source IP as 32-bit int
     * @param dstIp Destination IP as 32-bit int
     * @param srcPort Source TCP port
     * @param dstPort Destination TCP port
     * @param seqNum TCP sequence number
     * @param ackNum TCP acknowledgment number
     * @param flags TCP flags (combination of TCP_SYN, TCP_ACK, etc.)
     * @param windowSize TCP window size (capped at 65535)
     * @param payload Optional payload data (null for control packets)
     * @return ByteBuffer positioned at 0, limited to total packet length
     */
    fun buildTcpPacket(
        srcIp: Int, dstIp: Int,
        srcPort: Int, dstPort: Int,
        seqNum: Long, ackNum: Long,
        flags: Int, windowSize: Int,
        payload: ByteArray? = null
    ): ByteBuffer {
        val payloadLen = payload?.size ?: 0
        val totalLen = IP_HEADER_SIZE + TCP_HEADER_SIZE + payloadLen
        val buf = ByteBuffer.allocateDirect(totalLen)
        buf.limit(totalLen)

        // --- IP Header (20 bytes) ---
        buf.put(0x45.toByte())          // Version=4, IHL=5
        buf.put(0x00.toByte())          // TOS
        buf.putShort(totalLen.toShort()) // Total Length
        buf.putShort(0)                 // Identification
        buf.putShort(0)                 // Flags + Fragment Offset
        buf.put(64.toByte())            // TTL = 64
        buf.put(PROTO_TCP.toByte())     // Protocol = TCP
        buf.putShort(0)                 // Checksum placeholder
        buf.putInt(srcIp)               // Source IP
        buf.putInt(dstIp)               // Destination IP

        // --- TCP Header (20 bytes) ---
        buf.putShort(srcPort.toShort()) // Source Port
        buf.putShort(dstPort.toShort()) // Destination Port
        buf.putInt(seqNum.toInt())      // Sequence Number
        buf.putInt(ackNum.toInt())      // Acknowledgment Number
        buf.put(0x50.toByte())          // Data Offset = 5 (20 bytes), no options
        buf.put(flags.toByte())         // TCP Flags
        val cappedWindow = windowSize.coerceAtMost(65535)
        buf.putShort(cappedWindow.toShort()) // Window Size
        buf.putShort(0)                 // Checksum placeholder
        buf.putShort(0)                 // Urgent Pointer

        // --- Payload ---
        if (payload != null) {
            buf.put(payload)
        }

        // Compute and insert checksums
        buf.putShort(10, computeIpChecksum(buf))
        val tcpSegmentLen = TCP_HEADER_SIZE + payloadLen
        buf.putShort(36, computeTcpChecksum(buf, srcIp, dstIp, tcpSegmentLen))

        buf.position(0)
        return buf
    }

    /**
     * Build a complete UDP packet (IP header + UDP header + payload).
     */
    fun buildUdpPacket(
        srcIp: Int, dstIp: Int,
        srcPort: Int, dstPort: Int,
        payload: ByteArray
    ): ByteBuffer {
        val udpLen = UDP_HEADER_SIZE + payload.size
        val totalLen = IP_HEADER_SIZE + udpLen
        val buf = ByteBuffer.allocateDirect(totalLen)
        buf.limit(totalLen)

        // --- IP Header (20 bytes) ---
        buf.put(0x45.toByte())
        buf.put(0x00.toByte())
        buf.putShort(totalLen.toShort())
        buf.putShort(0)
        buf.putShort(0)
        buf.put(64.toByte())
        buf.put(PROTO_UDP.toByte())
        buf.putShort(0)
        buf.putInt(srcIp)
        buf.putInt(dstIp)

        // --- UDP Header (8 bytes) ---
        buf.putShort(srcPort.toShort())
        buf.putShort(dstPort.toShort())
        buf.putShort(udpLen.toShort())
        buf.putShort(0)    // Checksum placeholder

        // --- Payload ---
        buf.put(payload)

        // Compute checksums
        buf.putShort(10, computeIpChecksum(buf))
        buf.putShort(26, computeUdpChecksum(buf, srcIp, dstIp, udpLen))

        buf.position(0)
        return buf
    }

    /**
     * Build a TCP RST packet (40 bytes, no payload).
     */
    fun buildRstPacket(
        srcIp: Int, dstIp: Int,
        srcPort: Int, dstPort: Int,
        seqNum: Long, ackNum: Long
    ): ByteBuffer {
        return buildTcpPacket(srcIp, dstIp, srcPort, dstPort, seqNum, ackNum, TCP_RST, 0)
    }

    /**
     * Write an IP header into an existing buffer at current position.
     * Buffer must have at least 20 bytes remaining.
     */
    fun writeIpHeader(
        buf: ByteBuffer, totalLength: Int,
        protocol: Int, srcIp: Int, dstIp: Int
    ) {
        val startPos = buf.position()
        buf.put(0x45.toByte())
        buf.put(0x00.toByte())
        buf.putShort(totalLength.toShort())
        buf.putShort(0)
        buf.putShort(0)
        buf.put(64.toByte())
        buf.put(protocol.toByte())
        buf.putShort(0)  // checksum placeholder
        buf.putInt(srcIp)
        buf.putInt(dstIp)
        // Compute checksum over the 20 bytes we just wrote
        buf.putShort(startPos + 10, computeIpChecksumAt(buf, startPos))
    }

    /**
     * Compute IPv4 header checksum per RFC 791.
     * One's complement sum of all 16-bit words in the header, excluding the checksum field.
     */
    fun computeIpChecksum(buf: ByteBuffer): Short {
        var sum = 0L
        for (i in 0 until IP_HEADER_SIZE step 2) {
            if (i != 10) { // skip checksum field
                sum += (buf.getShort(i).toLong() and 0xFFFF)
            }
        }
        while (true) {
            val carry = sum shr 16
            if (carry == 0L) return sum.inv().toShort()
            sum = (sum and 0xFFFF) + carry
        }
    }

    /**
     * Compute IP checksum at an arbitrary offset within a buffer.
     */
    private fun computeIpChecksumAt(buf: ByteBuffer, offset: Int): Short {
        var sum = 0L
        for (i in 0 until IP_HEADER_SIZE step 2) {
            if (i != 10) {
                sum += (buf.getShort(offset + i).toLong() and 0xFFFF)
            }
        }
        while (true) {
            val carry = sum shr 16
            if (carry == 0L) return sum.inv().toShort()
            sum = (sum and 0xFFFF) + carry
        }
    }

    /**
     * Compute TCP checksum per RFC 793 (pseudo-header + TCP segment).
     *
     * @param buf Buffer containing the full packet (IP + TCP)
     * @param srcIp Source IP as 32-bit int
     * @param dstIp Destination IP as 32-bit int
     * @param tcpLen Length of TCP segment (header + data)
     */
    fun computeTcpChecksum(buf: ByteBuffer, srcIp: Int, dstIp: Int, tcpLen: Int): Short {
        // Pseudo-header sum
        var sum = ((srcIp.toLong() shr 16) and 0xFFFF) + (srcIp.toLong() and 0xFFFF) +
                  ((dstIp.toLong() shr 16) and 0xFFFF) + (dstIp.toLong() and 0xFFFF) +
                  PROTO_TCP.toLong() + tcpLen.toLong()

        // Sum TCP segment words (starting at offset 20)
        for (i in 0 until tcpLen step 2) {
            val offset = i + IP_HEADER_SIZE
            if (offset != 36) { // skip checksum field at offset 36
                var word = (buf.get(offset).toInt() and 0xFF) shl 8
                if (i + 1 < tcpLen) {
                    word = word or (buf.get(offset + 1).toInt() and 0xFF)
                }
                sum += word.toLong()
            }
        }

        // Fold carries
        while (true) {
            val carry = sum shr 16
            if (carry == 0L) return sum.inv().toShort()
            sum = (sum and 0xFFFF) + carry
        }
    }

    /**
     * Compute UDP checksum (pseudo-header + UDP segment).
     */
    fun computeUdpChecksum(buf: ByteBuffer, srcIp: Int, dstIp: Int, udpLen: Int): Short {
        var sum = ((srcIp.toLong() shr 16) and 0xFFFF) + (srcIp.toLong() and 0xFFFF) +
                  ((dstIp.toLong() shr 16) and 0xFFFF) + (dstIp.toLong() and 0xFFFF) +
                  PROTO_UDP.toLong() + udpLen.toLong()

        for (i in 0 until udpLen step 2) {
            val offset = i + IP_HEADER_SIZE
            if (offset != 26) { // skip checksum field at offset 26
                var word = (buf.get(offset).toInt() and 0xFF) shl 8
                if (i + 1 < udpLen) {
                    word = word or (buf.get(offset + 1).toInt() and 0xFF)
                }
                sum += word.toLong()
            }
        }

        while (true) {
            val carry = sum shr 16
            if (carry == 0L) return sum.inv().toShort()
            sum = (sum and 0xFFFF) + carry
        }
    }

    /**
     * Parse TCP flags from a byte into a human-readable string.
     */
    fun flagsToString(flags: Int): String {
        val parts = mutableListOf<String>()
        if (flags and TCP_SYN != 0) parts.add("SYN")
        if (flags and TCP_ACK != 0) parts.add("ACK")
        if (flags and TCP_FIN != 0) parts.add("FIN")
        if (flags and TCP_RST != 0) parts.add("RST")
        if (flags and TCP_PSH != 0) parts.add("PSH")
        return parts.joinToString("|")
    }
}

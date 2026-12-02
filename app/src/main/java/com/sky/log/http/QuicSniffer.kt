package com.sky.log.http

import java.io.ByteArrayOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Minimal QUIC long-header parser. It can identify Initial packets and their connection
 * IDs without decrypting them. HTTP/3 headers and bodies travel in 1-RTT packets and are
 * not visible without TLS keys.
 */
object QuicSniffer {

    data class Initial(
        val version: Int,
        val destinationConnectionId: String,
        val sourceConnectionId: String,
        val packetLength: Int,
    ) {
        fun details(tls: HttpSniffer.TlsInfo? = null): String = buildString {
            append("QUIC Initial")
            append("\nVersion: 0x").append(version.toString(16).padStart(8, '0'))
            append("\nDCID: ").append(destinationConnectionId)
            append("\nSCID: ").append(sourceConnectionId)
            append("\nFirst packet: ").append(packetLength).append(" B")
            if (tls != null) {
                append('\n').append(tls.details())
            } else {
                append("\nHTTP/3 headers and body are encrypted with TLS 1.3 keys.")
            }
        }
    }

    fun parseInitial(bytes: ByteArray, length: Int = bytes.size): Initial? {
        val end = minOf(length, bytes.size)
        if (end < 7) return null
        val first = bytes[0].toInt() and 0xFF
        if (first and 0x80 == 0) return null
        if (first and 0x30 != 0) return null // not an Initial packet
        val version = ((bytes[1].toInt() and 0xFF) shl 24) or
            ((bytes[2].toInt() and 0xFF) shl 16) or
            ((bytes[3].toInt() and 0xFF) shl 8) or
            (bytes[4].toInt() and 0xFF)
        if (version == 0) return null
        var i = 5
        val dcidLength = bytes[i].toInt() and 0xFF
        i += 1
        if (i + dcidLength > end) return null
        val dcid = hex(bytes, i, dcidLength)
        i += dcidLength
        if (i >= end) return null
        val scidLength = bytes[i].toInt() and 0xFF
        i += 1
        if (i + scidLength > end) return null
        val scid = hex(bytes, i, scidLength)
        i += scidLength
        val token = readVarInt(bytes, i, end) ?: return null
        i += token.second
        if (i + token.first > end) return null
        i += token.first.toInt()
        val packetLength = readVarInt(bytes, i, end) ?: return null
        if (i + packetLength.second + packetLength.first > end) return null
        return Initial(version, dcid, scid, end)
    }

    /**
     * Decrypts a QUIC v1 Initial packet and returns the TLS ClientHello metadata.
     * Initial keys are derived from the public DCID and salt, so this does not need any
     * application key. Returns null for QUIC v2, fragmented hello or malformed packets.
     */
    fun parseTlsInfo(packet: ByteArray, length: Int = packet.size): HttpSniffer.TlsInfo? {
        return runCatching { parseTlsInfoOrThrow(packet, length) }.getOrNull()
    }

    private fun parseTlsInfoOrThrow(packet: ByteArray, length: Int): HttpSniffer.TlsInfo? {
        val end = minOf(length, packet.size)
        if (end < 20) return null
        if (packet[0].toInt() and 0x80 == 0) return null
        if (packet[0].toInt() and 0x30 != 0) return null
        val version = ((packet[1].toInt() and 0xFF) shl 24) or
            ((packet[2].toInt() and 0xFF) shl 16) or
            ((packet[3].toInt() and 0xFF) shl 8) or
            (packet[4].toInt() and 0xFF)
        if (version != 0x00000001) return null

        var i = 5
        val dcidLength = packet[i].toInt() and 0xFF
        i += 1
        if (i + dcidLength > end) return null
        val dcid = packet.copyOfRange(i, i + dcidLength)
        i += dcidLength
        if (i >= end) return null
        val scidLength = packet[i].toInt() and 0xFF
        i += 1 + scidLength
        if (i > end) return null
        val token = readVarInt(packet, i, end) ?: return null
        i += token.second
        if (i + token.first > end) return null
        i += token.first.toInt()
        val lengthField = readVarInt(packet, i, end) ?: return null
        i += lengthField.second
        val packetNumberOffset = i
        if (packetNumberOffset + 4 + 16 > end) return null
        val sampleOffset = packetNumberOffset + 4

        val initialSecret = hkdfExtract(QUIC_V1_SALT, dcid)
        val clientSecret = hkdfExpandLabel(initialSecret, "client in", ByteArray(0), 32)
        val key = hkdfExpandLabel(clientSecret, "quic key", ByteArray(0), 16)
        val iv = hkdfExpandLabel(clientSecret, "quic iv", ByteArray(0), 12)
        val hp = hkdfExpandLabel(clientSecret, "quic hp", ByteArray(0), 16)

        val sample = packet.copyOfRange(sampleOffset, sampleOffset + 16)
        val mask = aesEcb(hp, sample)
        val first = (packet[0].toInt() and 0xFF) xor (mask[0].toInt() and 0x0F)
        val packetNumberLength = (first and 0x03) + 1
        if (packetNumberOffset + packetNumberLength > end) return null
        var packetNumber = 0L
        val header = packet.copyOfRange(0, packetNumberOffset + packetNumberLength)
        header[0] = first.toByte()
        for (n in 0 until packetNumberLength) {
            val decoded = ((packet[packetNumberOffset + n].toInt() and 0xFF) xor
                (mask[1 + n].toInt() and 0xFF))
            header[packetNumberOffset + n] = decoded.toByte()
            packetNumber = (packetNumber shl 8) or decoded.toLong()
        }

        val payloadOffset = packetNumberOffset + packetNumberLength
        val payloadEnd = minOf(end, packetNumberOffset + lengthField.first.toInt())
        if (payloadEnd <= payloadOffset) return null
        val ciphertext = packet.copyOfRange(payloadOffset, payloadEnd)
        if (ciphertext.size <= 16) return null

        val nonce = iv.copyOf(12)
        for (n in 0 until 8) {
            val shift = (7 - n) * 8
            val value = ((packetNumber ushr shift) and 0xFF).toInt()
            nonce[nonce.size - 1 - n] = (nonce[nonce.size - 1 - n].toInt() xor value).toByte()
        }
        val plain = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(header)
            cipher.doFinal(ciphertext)
        } catch (_: Throwable) {
            return null
        }

        var p = 0
        while (p < plain.size) {
            val type = readVarInt(plain, p, plain.size) ?: return null
            p += type.second
            when (type.first) {
                0x06L -> {
                    val offset = readVarInt(plain, p, plain.size) ?: return null
                    p += offset.second
                    val frameLength = readVarInt(plain, p, plain.size) ?: return null
                    p += frameLength.second
                    val frameEnd = minOf(plain.size, p + frameLength.first.toInt())
                    if (frameEnd <= p) return null
                    val handshake = plain.copyOfRange(p, frameEnd)
                    if (handshake.isEmpty() || (handshake[0].toInt() and 0xFF) != 0x01) return null
                    val record = ByteArray(5 + handshake.size)
                    record[0] = 0x16
                    record[1] = 0x03
                    record[2] = 0x01
                    record[3] = ((handshake.size ushr 8) and 0xFF).toByte()
                    record[4] = (handshake.size and 0xFF).toByte()
                    System.arraycopy(handshake, 0, record, 5, handshake.size)
                    return HttpSniffer.parseTlsClientHello(record)
                }
                0x00L, 0x01L -> Unit
                else -> return null
            }
        }
        return null
    }

    internal fun initialForTest(dcid: ByteArray): ByteArray = hkdfExtract(QUIC_V1_SALT, dcid)

    internal fun saltForTest(): ByteArray = QUIC_V1_SALT

    internal fun clientKeysForTest(dcid: ByteArray): Triple<ByteArray, ByteArray, ByteArray> {
        val initialSecret = hkdfExtract(QUIC_V1_SALT, dcid)
        val clientSecret = hkdfExpandLabel(initialSecret, "client in", ByteArray(0), 32)
        return Triple(
            hkdfExpandLabel(clientSecret, "quic key", ByteArray(0), 16),
            hkdfExpandLabel(clientSecret, "quic iv", ByteArray(0), 12),
            hkdfExpandLabel(clientSecret, "quic hp", ByteArray(0), 16),
        )
    }

    private fun hkdfExtract(salt: ByteArray, ikm: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        return mac.doFinal(ikm)
    }

    private fun hkdfExpandLabel(
        secret: ByteArray,
        label: String,
        context: ByteArray,
        length: Int,
    ): ByteArray {
        val fullLabel = "tls13 $label".toByteArray(Charsets.US_ASCII)
        val info = ByteArrayOutputStream()
        info.write((length ushr 8) and 0xFF)
        info.write(length and 0xFF)
        info.write(fullLabel.size)
        info.write(fullLabel)
        info.write(context.size)
        info.write(context)
        return hkdfExpand(secret, info.toByteArray(), length)
    }

    private fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val output = ByteArrayOutputStream()
        var previous = ByteArray(0)
        var counter = 1
        while (output.size() < length) {
            mac.reset()
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            output.write(previous)
            counter++
        }
        return output.toByteArray().copyOf(length)
    }

    private fun aesEcb(key: ByteArray, input: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(input)
    }

    private val QUIC_V1_SALT = byteArrayOf(
        0x38, 0x76, 0x2c, 0xf7.toByte(), 0xf5.toByte(), 0x59, 0x34, 0xb3.toByte(),
        0x4d, 0x17, 0x9a.toByte(), 0xe6.toByte(), 0xa4.toByte(), 0xc8.toByte(), 0x0c, 0xad.toByte(),
        0xcc.toByte(), 0xbb.toByte(), 0x7f, 0x0a,
    )

    private fun readVarInt(bytes: ByteArray, offset: Int, end: Int): Pair<Long, Int>? {
        if (offset >= end) return null
        val first = bytes[offset].toInt() and 0xFF
        val prefix = first ushr 6
        val size = 1 shl prefix
        if (offset + size > end) return null
        var value = (first and 0x3F).toLong()
        for (i in 1 until size) {
            value = (value shl 8) or (bytes[offset + i].toInt() and 0xFF).toLong()
        }
        return value to size
    }

    private fun hex(bytes: ByteArray, offset: Int, length: Int): String =
        bytes.copyOfRange(offset, offset + length).joinToString("") {
            (it.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
}

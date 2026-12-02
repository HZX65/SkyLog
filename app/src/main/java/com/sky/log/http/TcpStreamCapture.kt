package com.sky.log.http

import com.sky.log.data.HttpRepository
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicLong

/**
 * Sniffs one TCP connection and records either an HTTP transaction (headers/body) or
 * a TLS ClientHello (SNI/ALPN/versions/ciphers). Used by both the root transparent
 * redirect and the no-root VPN SOCKS relay.
 */
class TcpStreamCapture(
    private val targetHost: String,
    private val targetPort: Int,
) {
    private val startAt = System.currentTimeMillis()
    private val upBytes = AtomicLong(0L)
    private val downBytes = AtomicLong(0L)
    private val clientPrefix = ByteArrayOutputStream(MAX_HTTP_HEAD)
    private val requestRaw = ByteArrayOutputStream(MAX_HTTP_PAYLOAD)
    private val responseRaw = ByteArrayOutputStream(MAX_HTTP_PAYLOAD)
    private var entryId: Long? = null
    private var status: Int? = null
    private var tlsCandidate = false
    private var protocol: String? = null
    private var requestHeadReady = false

    fun onClient(chunk: ByteArray, length: Int) {
        upBytes.addAndGet(length.toLong())
        if (protocol == null) {
            if (clientPrefix.size() < MAX_HTTP_HEAD && length > 0) {
                clientPrefix.write(chunk, 0, minOf(length, MAX_HTTP_HEAD - clientPrefix.size()))
            }
            detectProtocol()
        }
        if (protocol == "HTTP") {
            if (requestRaw.size() < MAX_HTTP_PAYLOAD) {
                requestRaw.write(chunk, 0, minOf(length, MAX_HTTP_PAYLOAD - requestRaw.size()))
            }
            if (!requestHeadReady) tryParseRequest()
        }
    }

    fun onServer(chunk: ByteArray, length: Int) {
        downBytes.addAndGet(length.toLong())
        if (protocol == "HTTP") {
            if (responseRaw.size() < MAX_HTTP_PAYLOAD) {
                responseRaw.write(chunk, 0, minOf(length, MAX_HTTP_PAYLOAD - responseRaw.size()))
            }
            if (status == null) {
                status = HttpSniffer.parseStatus(responseRaw.toByteArray())
            }
        }
    }

    fun finish() {
        val id = entryId
        val proto = protocol
        if (id != null && proto != null) {
            val request = if (proto == "HTTP") splitHttp(requestRaw.toByteArray()) else null
            val response = if (proto == "HTTP") splitHttp(responseRaw.toByteArray()) else null
            HttpRepository.finish(
                id = id,
                status = status,
                requestBytes = upBytes.get(),
                responseBytes = downBytes.get(),
                durationMs = (System.currentTimeMillis() - startAt).coerceAtLeast(0L),
                requestHeaders = request?.first,
                requestBody = request?.second,
                responseHeaders = response?.first,
                responseBody = response?.second,
            )
        } else if (tlsCandidate) {
            val id2 = HttpRepository.add(
                protocol = "HTTPS",
                method = "TLS",
                host = targetHost,
                port = targetPort,
                path = null,
                note = "unparsed ClientHello",
            )
            HttpRepository.finish(
                id2,
                null,
                upBytes.get(),
                downBytes.get(),
                (System.currentTimeMillis() - startAt).coerceAtLeast(0L),
            )
        } else if (upBytes.get() + downBytes.get() > 0L) {
            val id3 = HttpRepository.add(
                protocol = "TCP",
                method = "TCP",
                host = targetHost,
                port = targetPort,
                path = null,
                note = null,
            )
            HttpRepository.finish(
                id3,
                null,
                upBytes.get(),
                downBytes.get(),
                (System.currentTimeMillis() - startAt).coerceAtLeast(0L),
            )
        }
    }

    private fun splitHttp(bytes: ByteArray): Pair<String, String>? {
        if (bytes.isEmpty()) return null
        val end = HttpSniffer.headerEnd(bytes)
        if (end <= 0) return null
        val headers = String(bytes, 0, end, Charsets.ISO_8859_1).trimEnd()
        val body = if (end < bytes.size) {
            String(bytes, end, bytes.size - end, Charsets.UTF_8)
        } else {
            ""
        }
        return headers to body
    }

    private fun detectProtocol() {
        val data = clientPrefix.toByteArray()
        if (data.isEmpty()) return
        val first = data[0].toInt() and 0xFF
        if (first == 0x16) {
            tlsCandidate = true
            val info = HttpSniffer.parseTlsClientHello(data)
            if (info != null) {
                protocol = "HTTPS"
                val host = info.sni?.takeIf { it.isNotBlank() } ?: targetHost
                entryId = HttpRepository.add(
                    protocol = "HTTPS",
                    method = "TLS",
                    host = host,
                    port = targetPort,
                    path = null,
                    details = info.details(),
                )
            }
        } else if (first in 'A'.code..'Z'.code) {
            val request = HttpSniffer.parseRequest(data)
            if (request != null) {
                protocol = "HTTP"
                entryId = HttpRepository.add(
                    protocol = "HTTP",
                    method = request.method,
                    host = request.host.ifBlank { targetHost },
                    port = request.port,
                    path = request.path,
                )
                requestHeadReady = true
            }
        }
    }

    private fun tryParseRequest() {
        if (entryId != null) return
        val request = HttpSniffer.parseRequest(clientPrefix.toByteArray())
        if (request != null) {
            protocol = "HTTP"
            entryId = HttpRepository.add(
                protocol = "HTTP",
                method = request.method,
                host = request.host.ifBlank { targetHost },
                port = request.port,
                path = request.path,
            )
            requestHeadReady = true
        }
    }

    companion object {
        const val MAX_HTTP_HEAD = 64 * 1024
        const val MAX_HTTP_PAYLOAD = 16 * 1024
    }
}

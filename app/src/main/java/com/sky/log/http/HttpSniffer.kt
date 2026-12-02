package com.sky.log.http

import java.net.URI

/**
 * Small, dependency-free parsers used by the HTTP/S relay. They only look at the first
 * bytes of a connection and never decrypt TLS payloads.
 */
object HttpSniffer {

    data class Request(
        val method: String,
        val host: String,
        val port: Int,
        val path: String?,
        val contentLength: Long = 0L,
        val chunked: Boolean = false,
    )

    fun headerEnd(bytes: ByteArray, length: Int = bytes.size): Int {
        val end = minOf(length, bytes.size)
        for (i in 3 until end) {
            if (bytes[i - 3] == 13.toByte() &&
                bytes[i - 2] == 10.toByte() &&
                bytes[i - 1] == 13.toByte() &&
                bytes[i] == 10.toByte()
            ) {
                return i + 1
            }
        }
        return -1
    }

    fun parseRequest(bytes: ByteArray, length: Int = bytes.size): Request? {
        val end = headerEnd(bytes, length)
        if (end <= 0) return null
        val text = String(bytes, 0, end, Charsets.ISO_8859_1)
        val lines = text.split("\r\n")
        if (lines.isEmpty()) return null
        val requestLine = lines.first().trim()
        val parts = requestLine.split(' ')
        if (parts.size < 3) return null
        val method = parts[0].uppercase()
        val target = parts[1]
        val headers = HashMap<String, String>()
        for (line in lines.drop(1)) {
            val separator = line.indexOf(':')
            if (separator <= 0) continue
            val name = line.substring(0, separator).trim().lowercase()
            val value = line.substring(separator + 1).trim()
            if (name.isNotEmpty()) headers[name] = value
        }
        val contentLength = headers["content-length"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val chunked = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true

        if (method == "CONNECT") {
            val (host, port) = splitHostPort(target, 443)
            return Request(method, host, port, null, contentLength, chunked)
        }

        if (target.startsWith("http://", ignoreCase = true) ||
            target.startsWith("https://", ignoreCase = true)
        ) {
            return try {
                val uri = URI(target)
                val host = uri.host ?: return null
                val schemePort = if (uri.scheme.equals("https", ignoreCase = true)) 443 else 80
                val port = if (uri.port > 0) uri.port else schemePort
                val path = buildString {
                    append(uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/")
                    uri.rawQuery?.let { append('?').append(it) }
                }
                Request(method, host, port, path, contentLength, chunked)
            } catch (_: Throwable) {
                null
            }
        }

        val hostHeader = headers["host"] ?: return null
        val (host, port) = splitHostPort(hostHeader, 80)
        if (host.isBlank()) return null
        return Request(method, host, port, target.ifBlank { "/" }, contentLength, chunked)
    }

    fun parseStatus(bytes: ByteArray, length: Int = bytes.size): Int? {
        val end = minOf(length, bytes.size)
        val text = String(bytes, 0, end, Charsets.ISO_8859_1)
        val start = text.indexOf("HTTP/1.")
        if (start < 0) return null
        val space = text.indexOf(' ', start)
        if (space < 0) return null
        if (space + 4 > text.length) return null
        return text.substring(space + 1, space + 4).toIntOrNull()
    }

    data class TlsInfo(
        val sni: String?,
        val alpn: List<String>,
        val versions: List<String>,
        val cipherSuites: List<String>,
    ) {
        fun details(): String = buildString {
            append("TLS ClientHello")
            sni?.let { append("\nSNI: ").append(it) }
            if (alpn.isNotEmpty()) append("\nALPN: ").append(alpn.joinToString(", "))
            if (versions.isNotEmpty()) append("\nVersions: ").append(versions.joinToString(", "))
            if (cipherSuites.isNotEmpty()) append("\nCipher suites: ").append(cipherSuites.joinToString(", "))
        }
    }

    public fun parseTlsClientHello(bytes: ByteArray, length: Int = bytes.size): TlsInfo? {
        val end = minOf(length, bytes.size)
        if (end < 9) return null
        if (u8(bytes, 0) != 0x16) return null
        if (u8(bytes, 5) != 0x01) return null

        var i = 9
        if (i + 34 > end) return null
        i += 2      // legacy_version
        i += 32     // random

        val sessionIdLength = u8(bytes, i)
        i += 1 + sessionIdLength
        if (i + 2 > end) return null
        val cipherLength = u16(bytes, i)
        i += 2
        if (i + cipherLength > end) return null
        val cipherSuites = ArrayList<String>()
        var c = i
        while (c + 2 <= i + cipherLength) {
            cipherSuites += "0x" + u16(bytes, c).toString(16).padStart(4, '0')
            c += 2
        }
        i += cipherLength
        if (i + 1 > end) return null
        val compressionLength = u8(bytes, i)
        i += 1 + compressionLength
        if (i + 2 > end) return null
        val extensionsLength = u16(bytes, i)
        i += 2
        val extensionsEnd = minOf(end, i + extensionsLength)

        var sni: String? = null
        val alpn = ArrayList<String>()
        val versions = ArrayList<String>()

        while (i + 4 <= extensionsEnd) {
            val type = u16(bytes, i)
            val extensionLength = u16(bytes, i + 2)
            i += 4
            if (i + extensionLength > extensionsEnd) break
            when (type) {
                0 -> {
                    if (i + 2 <= extensionsEnd) {
                        val listLength = u16(bytes, i)
                        var j = i + 2
                        val listEnd = minOf(i + 2 + listLength, i + extensionLength)
                        while (j + 3 <= listEnd) {
                            val nameType = u8(bytes, j)
                            val nameLength = u16(bytes, j + 1)
                            j += 3
                            if (j + nameLength > listEnd) break
                            if (nameType == 0 && nameLength > 0) {
                                sni = String(bytes, j, nameLength, Charsets.US_ASCII)
                            }
                            j += nameLength
                        }
                    }
                }
                16 -> {
                    if (i + 2 <= extensionsEnd) {
                        val listLength = u16(bytes, i)
                        var j = i + 2
                        val listEnd = minOf(i + 2 + listLength, i + extensionLength)
                        while (j + 1 <= listEnd) {
                            val nameLength = u8(bytes, j)
                            j += 1
                            if (j + nameLength > listEnd) break
                            alpn += String(bytes, j, nameLength, Charsets.US_ASCII)
                            j += nameLength
                        }
                    }
                }
                43 -> {
                    if (i + 1 <= extensionsEnd) {
                        val listLength = u8(bytes, i)
                        var j = i + 1
                        val listEnd = minOf(i + 1 + listLength, i + extensionLength)
                        while (j + 2 <= listEnd) {
                            versions += "0x" + u16(bytes, j).toString(16).padStart(4, '0')
                            j += 2
                        }
                    }
                }
            }
            i += extensionLength
        }
        return TlsInfo(sni, alpn, versions, cipherSuites)
    }

    fun parseSni(bytes: ByteArray, length: Int = bytes.size): String? =
        runCatching { parseTlsClientHello(bytes, length)?.sni }.getOrNull()

    private fun splitHostPort(value: String, defaultPort: Int): Pair<String, Int> {
        val clean = value.trim()
        if (clean.isEmpty()) return "" to defaultPort
        if (clean.startsWith("[")) {
            val close = clean.indexOf(']')
            if (close > 0) {
                val host = clean.substring(1, close)
                val rest = clean.substring(close + 1)
                val port = rest.removePrefix(":").toIntOrNull() ?: defaultPort
                return host to port
            }
        }
        val first = clean.indexOf(':')
        val last = clean.lastIndexOf(':')
        if (first > 0 && first == last) {
            val host = clean.substring(0, first)
            val port = clean.substring(first + 1).toIntOrNull() ?: defaultPort
            if (host.isNotBlank()) return host to port
        }
        return clean to defaultPort
    }

    private fun u8(bytes: ByteArray, index: Int): Int =
        bytes[index].toInt() and 0xFF

    private fun u16(bytes: ByteArray, index: Int): Int =
        ((bytes[index].toInt() and 0xFF) shl 8) or (bytes[index + 1].toInt() and 0xFF)
}

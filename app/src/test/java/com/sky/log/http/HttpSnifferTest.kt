package com.sky.log.http

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class HttpSnifferTest {

    @Test
    fun parsesAKeepAliveRequestHead() {
        val head = (
            "GET /v1/items?page=2 HTTP/1.1\r\n" +
                "Host: api.example.com:8080\r\n" +
                "User-Agent: SkyLogTest\r\n" +
                "\r\n"
            ).toByteArray(Charsets.ISO_8859_1)

        val request = HttpSniffer.parseRequest(head)
        assertEquals("GET", request?.method)
        assertEquals("api.example.com", request?.host)
        assertEquals(8080, request?.port)
        assertEquals("/v1/items?page=2", request?.path)
    }

    @Test
    fun parsesAnAbsoluteRequestTarget() {
        val head = (
            "POST http://example.com/upload HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Content-Length: 12\r\n" +
                "\r\n"
            ).toByteArray(Charsets.ISO_8859_1)

        val request = HttpSniffer.parseRequest(head)
        assertEquals("POST", request?.method)
        assertEquals("example.com", request?.host)
        assertEquals(80, request?.port)
        assertEquals("/upload", request?.path)
        assertEquals(12L, request?.contentLength)
    }

    @Test
    fun parsesResponseStatus() {
        val response = "HTTP/1.1 204 No Content\r\nServer: test\r\n\r\n"
            .toByteArray(Charsets.ISO_8859_1)
        assertEquals(204, HttpSniffer.parseStatus(response))
    }

    @Test
    fun extractsSniFromClientHello() {
        val hello = clientHello("api.example.com")
        assertEquals("api.example.com", HttpSniffer.parseSni(hello))
    }

    @Test
    fun returnsNullWhenSniIsMissing() {
        val hello = clientHello(null)
        assertNull(HttpSniffer.parseSni(hello))
    }

    @Test
    fun ignoresNonTlsBytes() {
        assertNull(HttpSniffer.parseSni("GET / HTTP/1.1\r\n\r\n".toByteArray()))
    }

    private fun clientHello(host: String?): ByteArray {
        val extensions = ByteArrayOutputStream()
        if (host != null) {
            val name = host.toByteArray(Charsets.US_ASCII)
            val entry = ByteArrayOutputStream().apply {
                write(0) // host_name
                write((name.size ushr 8) and 0xFF)
                write(name.size and 0xFF)
                write(name)
            }.toByteArray()
            val list = ByteArrayOutputStream().apply {
                write(((entry.size) ushr 8) and 0xFF)
                write(entry.size and 0xFF)
                write(entry)
            }.toByteArray()
            extensions.write(0)
            extensions.write(0) // server_name
            val bodyLength = list.size
            extensions.write((bodyLength ushr 8) and 0xFF)
            extensions.write(bodyLength and 0xFF)
            extensions.write(list)
        }
        val ext = extensions.toByteArray()

        val handshakeBody = ByteArrayOutputStream().apply {
            write(0x03)
            write(0x03) // legacy_version
            write(ByteArray(32)) // random
            write(0) // session id length
            write(0x00)
            write(0x02)
            write(0x13)
            write(0x01) // cipher suite
            write(0x01)
            write(0x00) // compression
            write((ext.size ushr 8) and 0xFF)
            write(ext.size and 0xFF)
            write(ext)
        }.toByteArray()

        val handshake = ByteArrayOutputStream().apply {
            write(0x01) // ClientHello
            write((handshakeBody.size ushr 16) and 0xFF)
            write((handshakeBody.size ushr 8) and 0xFF)
            write(handshakeBody.size and 0xFF)
            write(handshakeBody)
        }.toByteArray()

        return ByteArrayOutputStream().apply {
            write(0x16)
            write(0x03)
            write(0x01)
            write((handshake.size ushr 8) and 0xFF)
            write(handshake.size and 0xFF)
            write(handshake)
        }.toByteArray().also {
            assertTrue(it.size > 9)
            assertEquals(0x16, it[0].toInt() and 0xFF)
        }
    }
}

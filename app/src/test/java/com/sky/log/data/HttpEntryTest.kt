package com.sky.log.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpEntryTest {

    @Test
    fun encryptedProtocolsShowOnlyTheEncryptedMarker() {
        val entry = HttpEntry(
            id = 1,
            timestamp = System.currentTimeMillis(),
            protocol = "HTTPS",
            method = "TLS",
            host = "example.com",
            port = 443,
            path = null,
            status = null,
            requestBytes = 120,
            responseBytes = 480,
            durationMs = 45,
            details = "TLS ClientHello\nSNI: example.com",
        )
        val block = entry.exportBlock()
        assertTrue(block.contains("URL: https://example.com"))
        assertTrue(block.contains("Payload:\n[Cifrado]"))
        assertTrue(block.contains("Header:\nTLS ClientHello"))
        assertTrue(block.trimEnd().endsWith("========================="))
    }

    @Test
    fun binaryHttpBodiesShowTheEncryptedMarker() {
        val entry = HttpEntry(
            id = 2,
            timestamp = System.currentTimeMillis(),
            protocol = "HTTP",
            method = "POST",
            host = "example.com",
            port = 80,
            path = "/upload",
            status = 200,
            requestBytes = 20,
            responseBytes = 10,
            durationMs = 12,
            requestBody = "\u0000\u0001\u0002\u0003",
            responseHeaders = "HTTP/1.1 200 OK",
        )
        val block = entry.exportBlock()
        assertTrue(block.contains("Response Code: 200 OK"))
        assertTrue(block.contains("Payload:\n[Cifrado]"))
        assertFalse(block.contains("\u0000"))
    }
}

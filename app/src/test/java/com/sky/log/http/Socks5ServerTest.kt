package com.sky.log.http

import com.sky.log.data.HttpRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets

class Socks5ServerTest {

    @Test
    fun capturesPlainHttpThroughTheLocalSocksRelay() {
        HttpRepository.clear()
        val http = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val httpThread = Thread {
            try {
                http.accept().use { client ->
                    val input = client.getInputStream()
                    val buffer = ByteArray(1024)
                    val head = StringBuilder()
                    while (!head.contains("\r\n\r\n")) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        head.append(String(buffer, 0, count, Charsets.ISO_8859_1))
                    }
                    val body = "hello from http"
                    client.getOutputStream().write(
                        (
                            "HTTP/1.1 200 OK\r\n" +
                                "Content-Length: ${body.length}\r\n" +
                                "Connection: close\r\n\r\n" +
                                body
                            ).toByteArray(Charsets.ISO_8859_1)
                    )
                    client.getOutputStream().flush()
                }
            } catch (_: Throwable) {
                // Test server closed.
            }
        }.apply { isDaemon = true; start() }

        val socks = Socks5Server("com.sky.log.test")
        val port = socks.start().getOrThrow()
        try {
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 4_000
                val output = socket.getOutputStream()
                val input = socket.getInputStream()
                output.write(byteArrayOf(5, 1, 0))
                output.flush()
                assertEquals(5, input.read())
                assertEquals(0, input.read())

                val targetPort = http.localPort
                output.write(
                    byteArrayOf(
                        5, 1, 0, 1,
                        127, 0, 0, 1,
                        (targetPort ushr 8).toByte(), targetPort.toByte(),
                    )
                )
                output.flush()
                val reply = readReply(input)
                assertEquals("SOCKS reply code", 0, reply)

                val request = "GET /hello HTTP/1.1\r\nHost: 127.0.0.1:$targetPort\r\nConnection: close\r\n\r\n"
                output.write(request.toByteArray(StandardCharsets.ISO_8859_1))
                output.flush()
                input.readBytes()
            }

            var entry = HttpRepository.entries.value.lastOrNull()
            repeat(40) {
                if (entry?.status == 200) return@repeat
                Thread.sleep(50)
                entry = HttpRepository.entries.value.lastOrNull()
            }
            assertEquals("HTTP", entry?.protocol)
            assertEquals("GET", entry?.method)
            assertEquals(200, entry?.status)
            assertEquals("/hello", entry?.path)
            assertTrue(entry?.requestHeaders.orEmpty().contains("GET /hello"))
            assertTrue(entry?.responseHeaders.orEmpty().contains("HTTP/1.1 200"))
            assertTrue(entry?.responseBody.orEmpty().contains("hello from http"))
            val block = entry?.exportBlock().orEmpty()
            assertTrue(block.contains("URL: http://127.0.0.1"))
            assertTrue(block.contains("Ms:"))
            assertTrue(block.contains("Traffic: ↑"))
            assertTrue(block.contains("Response Code: 200 OK"))
            assertTrue(block.contains("Header:"))
            assertTrue(block.contains("Payload:"))
            assertTrue(block.trimEnd().endsWith("========================="))
        } finally {
            socks.stop()
            try {
                http.close()
            } catch (_: Throwable) {
                // Best effort.
            }
        }
    }


    @Test
    fun recordsGenericTcpConnections() {
        HttpRepository.clear()
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            try {
                server.accept().use { client ->
                    val buffer = ByteArray(64)
                    val count = client.getInputStream().read(buffer)
                    if (count > 0) {
                        client.getOutputStream().write(buffer, 0, count)
                        client.getOutputStream().flush()
                    }
                }
            } catch (_: Throwable) {
                // Test server closed.
            }
        }.apply { isDaemon = true; start() }

        val socks = Socks5Server("com.sky.log.test")
        val port = socks.start().getOrThrow()
        try {
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 4_000
                val output = socket.getOutputStream()
                val input = socket.getInputStream()
                output.write(byteArrayOf(5, 1, 0))
                output.flush()
                input.read(); input.read()
                val target = server.localPort
                output.write(
                    byteArrayOf(
                        5, 1, 0, 1, 127, 0, 0, 1,
                        (target ushr 8).toByte(), target.toByte(),
                    )
                )
                output.flush()
                assertEquals(0, readReply(input))
                output.write("raw-tcp".toByteArray())
                output.flush()
                input.readBytes()
            }
            var entry = HttpRepository.entries.value.lastOrNull()
            repeat(40) {
                if (entry != null) return@repeat
                Thread.sleep(50)
                entry = HttpRepository.entries.value.lastOrNull()
            }
            assertEquals("TCP", entry?.protocol)
            assertTrue(entry?.requestHeaders.isNullOrBlank())
            assertTrue(entry?.exportBlock().orEmpty().contains("URL: tcp://127.0.0.1"))
            assertTrue(entry?.exportBlock().orEmpty().trimEnd().endsWith("========================="))
        } finally {
            socks.stop()
            try {
                server.close()
            } catch (_: Throwable) {
                // Best effort.
            }
        }
    }

    @Test
    fun capturesQuicInitialThroughUdpAssociate() {
        HttpRepository.clear()
        val udpServer = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val received = java.util.concurrent.atomic.AtomicBoolean(false)
        val udpThread = Thread {
            try {
                val buffer = ByteArray(4096)
                val packet = DatagramPacket(buffer, buffer.size)
                udpServer.receive(packet)
                received.set(packet.length > 0)
            } catch (_: Throwable) {
                // Test server closed.
            }
        }.apply { isDaemon = true; start() }

        val socks = Socks5Server("com.sky.log.test")
        val port = socks.start().getOrThrow()
        try {
            Socket("127.0.0.1", port).use { control ->
                control.soTimeout = 4_000
                val output = control.getOutputStream()
                val input = control.getInputStream()
                output.write(byteArrayOf(5, 1, 0))
                output.flush()
                input.read(); input.read()

                output.write(byteArrayOf(5, 3, 0, 1, 127, 0, 0, 1, 0, 0))
                output.flush()
                val reply = ByteArray(10)
                var offset = 0
                while (offset < reply.size) {
                    val count = input.read(reply, offset, reply.size - offset)
                    if (count < 0) break
                    offset += count
                }
                assertEquals(0, reply[1].toInt())
                val relayPort = ((reply[8].toInt() and 0xFF) shl 8) or (reply[9].toInt() and 0xFF)
                val targetPort = udpServer.localPort

                val dcid = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
                val scid = byteArrayOf(9, 10, 11, 12)
                val initial = byteArrayOf(
                    0xC0.toByte(), 0, 0, 0, 1,
                    8, *dcid, 4, *scid, 0, 2, 0, 0,
                )
                val udpHeader = byteArrayOf(
                    0, 0, 0, 1, 127, 0, 0, 1,
                    (targetPort ushr 8).toByte(), targetPort.toByte(),
                )
                DatagramSocket().use { client ->
                    val payload = udpHeader + initial
                    client.send(
                        DatagramPacket(
                            payload,
                            payload.size,
                            InetAddress.getByName("127.0.0.1"),
                            relayPort,
                        )
                    )
                }
                repeat(40) {
                    if (received.get()) return@repeat
                    Thread.sleep(50)
                }
                assertTrue(received.get())
                var entry = HttpRepository.entries.value.lastOrNull()
                repeat(40) {
                    if (entry != null) return@repeat
                    Thread.sleep(50)
                    entry = HttpRepository.entries.value.lastOrNull()
                }
                assertEquals("QUIC", entry?.protocol)
                assertEquals(targetPort, entry?.port)
                assertTrue(entry?.details.orEmpty().contains("QUIC Initial"))
            }
        } finally {
            socks.stop()
            udpServer.close()
        }
    }

    private fun readReply(input: InputStream): Int {
        val header = ByteArray(10)
        var offset = 0
        while (offset < header.size) {
            val count = input.read(header, offset, header.size - offset)
            if (count < 0) return -1
            offset += count
        }
        return header[1].toInt() and 0xFF
    }
}

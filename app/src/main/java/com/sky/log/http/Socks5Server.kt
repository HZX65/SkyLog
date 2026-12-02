package com.sky.log.http

import com.sky.log.data.HttpRepository
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Local SOCKS5 server used by hev-socks5-tunnel.
 *
 * It implements CONNECT (TCP) and UDP ASSOCIATE (UDP) so the VPN keeps normal connectivity
 * while SkyLog records connection metadata and, for cleartext HTTP, the request/response
 * headers and body. TLS and QUIC payloads stay encrypted.
 */
class Socks5Server(
    private val packageName: String,
    private val port: Int = 0,
) {

    private val pool = Executors.newCachedThreadPool()
    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)
    private val tcpClients = ConcurrentHashMap.newKeySet<Socket>()
    private val quicEntries = ConcurrentHashMap<String, QuicTrack>()
    private val udpFlows = ConcurrentHashMap<String, UdpFlow>()
    private val udpAssociations = ConcurrentHashMap.newKeySet<UdpAssociation>()

    fun start(): Result<Int> {
        if (!running.compareAndSet(false, true)) return Result.success(port)
        val socket = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
            }
        } catch (t: Throwable) {
            running.set(false)
            pool.shutdownNow()
            return Result.failure(t)
        }
        serverSocket = socket
        HttpRepository.begin(packageName, "vpn")
        pool.execute { acceptLoop(socket) }
        return Result.success(socket.localPort)
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
            // Best effort.
        }
        serverSocket = null
        tcpClients.toList().forEach { closeQuietly(it) }
        tcpClients.clear()
        udpAssociations.toList().forEach { it.close() }
        udpAssociations.clear()
        finishQuic()
        finishUdpFlows()
        pool.shutdownNow()
        HttpRepository.markStopped()
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running.get()) {
            val client = try {
                server.accept()
            } catch (_: Throwable) {
                break
            }
            tcpClients += client
            pool.execute {
                try {
                    client.soTimeout = 15_000
                    handle(client)
                } catch (_: Throwable) {
                    // A broken SOCKS session is not fatal.
                } finally {
                    tcpClients -= client
                    closeQuietly(client)
                }
            }
        }
    }

    private fun handle(client: Socket) {
        val input = client.getInputStream()
        val output = client.getOutputStream()

        val version = input.read()
        if (version != 5) return
        val methodCount = input.read()
        if (methodCount <= 0) return
        val methods = ByteArray(methodCount)
        if (!readFully(input, methods)) return
        if (methods.none { (it.toInt() and 0xFF) == 0 }) {
            output.write(byteArrayOf(5, 0xFF.toByte()))
            output.flush()
            return
        }
        output.write(byteArrayOf(5, 0))
        output.flush()

        val header = ByteArray(4)
        if (!readFully(input, header)) return
        if (header[0].toInt() != 5) return
        val command = header[1].toInt() and 0xFF
        val address = readAddress(input, header[3].toInt() and 0xFF) ?: run {
            reply(output, 0x08)
            return
        }

        when (command) {
            0x01 -> connectTcp(client, output, address)
            0x03 -> associateUdp(client, output, address)
            else -> reply(output, 0x07)
        }
    }

    private fun connectTcp(client: Socket, output: OutputStream, target: Target) {
        val upstream = try {
            Socket().apply {
                tcpNoDelay = true
                keepAlive = true
                connect(InetSocketAddress(target.host, target.port), 12_000)
            }
        } catch (_: Throwable) {
            reply(output, 0x05)
            return
        }

        try {
            reply(output, 0x00)
        } catch (_: Throwable) {
            closeQuietly(upstream)
            return
        }

        val tracker = TcpStreamCapture(target.host, target.port)
        val upstreamToClient = Thread {
            try {
                pump(upstream.getInputStream(), client.getOutputStream()) { chunk, length ->
                    tracker.onServer(chunk, length)
                }
            } catch (_: Throwable) {
                // Connection closed.
            } finally {
                try {
                    client.shutdownOutput()
                } catch (_: Throwable) {
                    // Best effort.
                }
            }
        }.apply {
            isDaemon = true
            name = "SkyLogSocks-S2C"
            start()
        }

        try {
            pump(client.getInputStream(), upstream.getOutputStream()) { chunk, length ->
                tracker.onClient(chunk, length)
            }
        } catch (_: Throwable) {
            // Connection closed.
        } finally {
            try {
                upstream.shutdownOutput()
            } catch (_: Throwable) {
                // Best effort.
            }
            upstreamToClient.join(2_000)
            closeQuietly(upstream)
            tracker.finish()
        }
    }

    private fun associateUdp(client: Socket, output: OutputStream, target: Target) {
        val relay = try {
            DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        } catch (_: Throwable) {
            reply(output, 0x01)
            return
        }
        val upstream = try {
            DatagramSocket()
        } catch (_: Throwable) {
            closeQuietly(relay)
            reply(output, 0x01)
            return
        }

        try {
            reply(output, 0x00, relay.localPort)
        } catch (_: Throwable) {
            closeQuietly(relay)
            closeQuietly(upstream)
            return
        }

        val association = UdpAssociation(relay, upstream)
        udpAssociations += association
        association.start()
        try {
            // The TCP control connection stays open while the UDP association is alive.
            client.soTimeout = 0
            val buffer = ByteArray(512)
            while (running.get() && client.getInputStream().read(buffer) >= 0) {
                // No data is expected after the ASSOCIATE reply.
            }
        } catch (_: Throwable) {
            // Control connection closed.
        } finally {
            association.close()
            udpAssociations -= association
        }
    }

    private inner class UdpAssociation(
        private val relay: DatagramSocket,
        private val upstream: DatagramSocket,
    ) {
        private val alive = AtomicBoolean(true)
        private val clientAddress = AtomicReference<SocketAddress?>(null)
        private var clientThread: Thread? = null
        private var upstreamThread: Thread? = null

        fun start() {
            clientThread = Thread {
                val buffer = ByteArray(65_535)
                while (alive.get()) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        relay.receive(packet)
                        clientAddress.set(packet.socketAddress)
                        val payload = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                        forwardFromClient(payload)
                    } catch (_: Throwable) {
                        break
                    }
                }
            }.apply {
                isDaemon = true
                name = "SkyLogSocks-UDP-C"
                start()
            }

            upstreamThread = Thread {
                val buffer = ByteArray(65_535)
                while (alive.get()) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        upstream.receive(packet)
                        val client = clientAddress.get() ?: continue
                        val data = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                        val source = packet.socketAddress as? java.net.InetSocketAddress
                        if (source != null) {
                            val key = source.address?.hostAddress + ":" + source.port
                            udpFlows[key]?.down?.addAndGet(data.size.toLong())
                        }
                        val wrapped = wrapUdp(packet.socketAddress, data)
                        relay.send(DatagramPacket(wrapped, wrapped.size, client))
                    } catch (_: Throwable) {
                        break
                    }
                }
            }.apply {
                isDaemon = true
                name = "SkyLogSocks-UDP-S"
                start()
            }
        }

        private fun forwardFromClient(data: ByteArray) {
            val parsed = parseUdpHeader(data) ?: return
            if (parsed.fragment != 0) return
            var quicHandled = false
            run {
                val initial = runCatching { QuicSniffer.parseInitial(parsed.payload) }.getOrNull()
                if (initial != null) {
                    quicHandled = true
                    val key = initial.destinationConnectionId
                    if (key.isNotBlank()) {
                        val track = quicEntries.getOrPut(key) {
                            val tls = QuicSniffer.parseTlsInfo(parsed.payload)
                            val host = tls?.sni?.takeIf { it.isNotBlank() }
                                ?: parsed.destination.host
                            val id = HttpRepository.add(
                                protocol = "QUIC",
                                method = "QUIC",
                                host = host,
                                port = parsed.destination.port,
                                path = null,
                                note = "Initial",
                                details = initial.details(tls),
                            )
                            QuicTrack(id)
                        }
                        track.up.addAndGet(parsed.payload.size.toLong())
                    }
                }
            }
            if (!quicHandled) {
                val key = parsed.destination.host + ":" + parsed.destination.port
                val flow = udpFlows.getOrPut(key) {
                    val id = HttpRepository.add(
                        protocol = "UDP",
                        method = "UDP",
                        host = parsed.destination.host,
                        port = parsed.destination.port,
                        path = null,
                    )
                    UdpFlow(id)
                }
                flow.up.addAndGet(parsed.payload.size.toLong())
            }
            try {
                upstream.send(
                    DatagramPacket(
                        parsed.payload,
                        parsed.payload.size,
                        InetSocketAddress(parsed.destination.host, parsed.destination.port),
                    )
                )
            } catch (_: Throwable) {
                // The destination may be unreachable; the app will retry.
            }
        }

        fun close() {
            if (!alive.compareAndSet(true, false)) return
            closeQuietly(relay)
            closeQuietly(upstream)
            clientThread?.interrupt()
            upstreamThread?.interrupt()
            finishUdpFlows()
        }
    }

    private data class QuicTrack(val id: Long, val startedAt: Long = System.currentTimeMillis()) {
        val up = AtomicLong(0L)
        val down = AtomicLong(0L)
    }

    private data class UdpFlow(val id: Long, val startedAt: Long = System.currentTimeMillis()) {
        val up = AtomicLong(0L)
        val down = AtomicLong(0L)
    }

    private fun finishUdpFlows() {
        val now = System.currentTimeMillis()
        udpFlows.values.forEach { flow: UdpFlow ->
            HttpRepository.finish(
                flow.id,
                null,
                flow.up.get(),
                flow.down.get(),
                (now - flow.startedAt).coerceAtLeast(0L),
            )
        }
        udpFlows.clear()
    }

    private fun finishQuic() {
        val now = System.currentTimeMillis()
        quicEntries.values.forEach { track ->
            HttpRepository.finish(
                track.id,
                null,
                track.up.get(),
                track.down.get(),
                (now - track.startedAt).coerceAtLeast(0L),
            )
        }
        quicEntries.clear()
    }

    private fun pump(
        input: InputStream,
        output: OutputStream,
        onChunk: (ByteArray, Int) -> Unit,
    ) {
        val buffer = ByteArray(16 * 1024)
        while (running.get()) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            output.write(buffer, 0, count)
            output.flush()
            onChunk(buffer, count)
        }
    }

    private fun readAddress(input: InputStream, atyp: Int): Target? {
        val host = when (atyp) {
            1 -> {
                val bytes = ByteArray(4)
                if (!readFully(input, bytes)) return null
                InetAddress.getByAddress(bytes).hostAddress ?: return null
            }
            3 -> {
                val length = input.read()
                if (length <= 0) return null
                val bytes = ByteArray(length)
                if (!readFully(input, bytes)) return null
                String(bytes, Charsets.US_ASCII)
            }
            4 -> {
                val bytes = ByteArray(16)
                if (!readFully(input, bytes)) return null
                InetAddress.getByAddress(bytes).hostAddress ?: return null
            }
            else -> return null
        }
        val portBytes = ByteArray(2)
        if (!readFully(input, portBytes)) return null
        val port = ((portBytes[0].toInt() and 0xFF) shl 8) or (portBytes[1].toInt() and 0xFF)
        // UDP ASSOCIATE legitimately uses port 0.
        return Target(host, port)
    }

    private fun parseUdpHeader(data: ByteArray): UdpHeader? {
        if (data.size < 4) return null
        if (data[0].toInt() != 0 || data[1].toInt() != 0) return null
        val fragment = data[2].toInt() and 0xFF
        var i = 3
        val atyp = data[i].toInt() and 0xFF
        i += 1
        val host = when (atyp) {
            1 -> {
                if (i + 4 > data.size) return null
                val address = InetAddress.getByAddress(data.copyOfRange(i, i + 4)).hostAddress ?: return null
                i += 4
                address
            }
            3 -> {
                if (i >= data.size) return null
                val length = data[i].toInt() and 0xFF
                i += 1
                if (length <= 0 || i + length > data.size) return null
                val address = String(data, i, length, Charsets.US_ASCII)
                i += length
                address
            }
            4 -> {
                if (i + 16 > data.size) return null
                val address = InetAddress.getByAddress(data.copyOfRange(i, i + 16)).hostAddress ?: return null
                i += 16
                address
            }
            else -> return null
        }
        if (i + 2 > data.size) return null
        val port = ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
        i += 2
        return UdpHeader(host, port, fragment, data.copyOfRange(i, data.size))
    }

    private fun wrapUdp(source: SocketAddress, payload: ByteArray): ByteArray {
        val address = source as? InetSocketAddress ?: return payload
        val host = address.address?.address ?: return payload
        val output = ByteArrayOutputStream(payload.size + 24)
        output.write(0)
        output.write(0)
        output.write(0)
        if (host.size == 4) {
            output.write(1)
            output.write(host)
        } else {
            output.write(4)
            output.write(host)
        }
        output.write((address.port ushr 8) and 0xFF)
        output.write(address.port and 0xFF)
        output.write(payload)
        return output.toByteArray()
    }

    private fun reply(output: OutputStream, code: Int, port: Int = 0) {
        output.write(byteArrayOf(5, code.toByte(), 0, 1, 127, 0, 0, 1))
        output.write((port ushr 8) and 0xFF)
        output.write(port and 0xFF)
        output.flush()
    }

    private fun readFully(input: InputStream, target: ByteArray): Boolean {
        var offset = 0
        while (offset < target.size) {
            val count = input.read(target, offset, target.size - offset)
            if (count < 0) return false
            offset += count
        }
        return true
    }

    private fun closeQuietly(closeable: java.io.Closeable?) {
        try {
            closeable?.close()
        } catch (_: Throwable) {
            // Best effort.
        }
    }

    private data class Target(val host: String, val port: Int)
    private data class UdpHeader(
        val destination: Target,
        val fragment: Int,
        val payload: ByteArray,
    ) {
        constructor(host: String, port: Int, fragment: Int, payload: ByteArray) :
            this(Target(host, port), fragment, payload)
    }

    companion object {
    }
}

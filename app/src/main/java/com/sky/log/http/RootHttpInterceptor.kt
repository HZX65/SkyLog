package com.sky.log.http

import android.content.Context
import com.sky.log.data.BackendType
import com.sky.log.data.HttpRepository
import com.sky.log.privileged.AccessManager
import com.sky.log.privileged.ShellResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Root capture path: iptables REDIRECT for the selected UID, transparent relays for
 * HTTP/TLS, and a Rust SO_ORIGINAL_DST helper for IP-literal TLS and missing Host headers.
 * It does not use a VPN, so Tailscale/ZeroTier can stay active.
 */
class RootHttpInterceptor(
    private val context: Context,
    private val packageName: String,
    private val uid: Int,
) {

    private val pool = Executors.newCachedThreadPool()
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val running = AtomicBoolean(false)

    private var http4: ServerSocket? = null
    private var http6: ServerSocket? = null

    suspend fun start(): Result<Unit> = withContext(Dispatchers.IO) {
        cleanupRules()
        val servers = ArrayList<ServerSocket>(2)
        try {
            val v4 = bind4(HTTP_PORT)
            servers += v4
            http4 = v4
            running.set(true)
            pool.execute { acceptLoop(v4) }

            // IPv6 is best effort; if the device lacks ip6tables or IPv6 loopback,
            // IPv4 capture still works.
            val v6 = runCatching { bind6(HTTP_PORT) }.getOrNull()
            if (v6 != null) {
                servers += v6
                http6 = v6
                pool.execute { acceptLoop(v6) }
            }

            val rules = addRules()
            if (!rules.ok) {
                closeServers()
                running.set(false)
                pool.shutdownNow()
                cleanupRules()
                return@withContext Result.failure(
                    IllegalStateException(
                        rules.output.ifBlank { "iptables rejected the HTTP/S redirect rules." }
                    )
                )
            }
            HttpRepository.begin(packageName, "root")
            Result.success(Unit)
        } catch (t: Throwable) {
            servers.forEach { closeQuietly(it) }
            closeServers()
            running.set(false)
            pool.shutdownNow()
            cleanupRules()
            Result.failure(t)
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        closeServers()
        clients.toList().forEach { closeQuietly(it) }
        clients.clear()
        pool.shutdownNow()
        HttpRepository.markStopped()
        Thread {
            runBlocking(Dispatchers.IO) { cleanupRules() }
        }.apply { isDaemon = true }.start()
    }

    private fun bind4(port: Int): ServerSocket =
        ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress("127.0.0.1", port))
        }

    private fun bind6(port: Int): ServerSocket =
        ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(java.net.InetAddress.getByName("::1"), port))
        }

    private fun acceptLoop(server: ServerSocket) {
        while (running.get()) {
            val socket = try {
                server.accept()
            } catch (_: Throwable) {
                break
            }
            clients += socket
            pool.execute {
                try {
                    socket.soTimeout = INITIAL_TIMEOUT_MS
                    handle(socket)
                } catch (_: Throwable) {
                    // A broken connection is normal; the app will retry.
                } finally {
                    clients -= socket
                    closeQuietly(socket)
                }
            }
        }
    }

    private fun handle(client: Socket) {
        val original = parseOriginal(NativeOriginalDst.lookup(client))
        val input = PushbackInputStream(BufferedInputStream(client.getInputStream()), 1)
        val first = input.read()
        if (first < 0) return
        if (first == 0x16) {
            handleTls(client, input, first.toByte(), original)
        } else if (original?.port == 80 || original?.port == 8080 ||
            (original == null && (first.toInt() and 0xFF) in 'A'.code..'Z'.code)
        ) {
            input.unread(first)
            handleHttp(client, input, original)
        } else {
            handleGeneric(client, first.toByte(), original)
        }
    }

    private fun handleGeneric(client: Socket, first: Byte, original: HostPort?) {
        if (original == null) return
        val upstream = try {
            connect(original.host, original.port)
        } catch (_: Throwable) {
            return
        }
        val tracker = TcpStreamCapture(original.host, original.port)
        try {
            upstream.getOutputStream().write(byteArrayOf(first))
            upstream.getOutputStream().flush()
            tracker.onClient(byteArrayOf(first), 1)
            relay(client, upstream, tracker)
        } catch (_: Throwable) {
            closeQuietly(upstream)
            tracker.finish()
        }
    }

    private fun handleHttp(
        client: Socket,
        input: PushbackInputStream,
        original: HostPort?,
    ) {
        val head = readHttpHead(input) ?: return
        val request = HttpSniffer.parseRequest(head)
        val host = request?.host?.takeIf { it.isNotBlank() } ?: original?.host ?: "unknown"
        val port = original?.port ?: request?.port?.takeIf { it > 0 } ?: 80
        if (host == "unknown") {
            val tracker = TcpStreamCapture(host, port)
            tracker.onClient(head, head.size)
            tracker.finish()
            return
        }
        val upstream = try {
            connect(host, port)
        } catch (_: Throwable) {
            val tracker = TcpStreamCapture(host, port)
            tracker.onClient(head, head.size)
            tracker.finish()
            return
        }
        val tracker = TcpStreamCapture(host, port)
        tracker.onClient(head, head.size)
        try {
            upstream.getOutputStream().write(head)
            upstream.getOutputStream().flush()
            relay(client, upstream, tracker)
        } catch (_: Throwable) {
            closeQuietly(upstream)
            tracker.finish()
        }
    }

    private fun handleTls(
        client: Socket,
        input: PushbackInputStream,
        first: Byte,
        original: HostPort?,
    ) {
        val record = readTlsRecord(input, first) ?: return
        val sni = HttpSniffer.parseSni(record)
        val host = sni?.takeIf { it.isNotBlank() } ?: original?.host ?: "unknown"
        val port = original?.port ?: 443
        if (host == "unknown") {
            val tracker = TcpStreamCapture(host, port)
            tracker.onClient(record, record.size)
            tracker.finish()
            return
        }
        val upstream = try {
            connect(host, port)
        } catch (_: Throwable) {
            val tracker = TcpStreamCapture(host, port)
            tracker.onClient(record, record.size)
            tracker.finish()
            return
        }
        val tracker = TcpStreamCapture(host, port)
        tracker.onClient(record, record.size)
        try {
            upstream.getOutputStream().write(record)
            upstream.getOutputStream().flush()
            relay(client, upstream, tracker)
        } catch (_: Throwable) {
            closeQuietly(upstream)
            tracker.finish()
        }
    }

    private fun relay(client: Socket, upstream: Socket, tracker: TcpStreamCapture) {
        try {
            client.soTimeout = 0
        } catch (_: Throwable) {
            // Already closed.
        }
        val upstreamToClient = Thread {
            try {
                copyLoop(upstream.getInputStream(), client.getOutputStream()) { chunk, length ->
                    tracker.onServer(chunk, length)
                }
            } catch (_: Throwable) {
                // Peer closed.
            } finally {
                try {
                    client.shutdownOutput()
                } catch (_: Throwable) {
                    // Best effort.
                }
            }
        }.apply {
            isDaemon = true
            name = "SkyLogRoot-S2C"
            start()
        }

        try {
            copyLoop(client.getInputStream(), upstream.getOutputStream()) { chunk, length ->
                tracker.onClient(chunk, length)
            }
        } catch (_: Throwable) {
            // Peer closed.
        } finally {
            try {
                upstream.shutdownOutput()
            } catch (_: Throwable) {
                // Best effort.
            }
            upstreamToClient.join(2_000)
            closeQuietly(upstream)
            closeQuietly(client)
            tracker.finish()
        }
    }

    private fun copyLoop(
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

    private fun readHttpHead(input: PushbackInputStream): ByteArray? {
        val output = ByteArrayOutputStream(8 * 1024)
        val buffer = ByteArray(4 * 1024)
        while (output.size() < MAX_HTTP_HEAD) {
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            val data = output.toByteArray()
            if (HttpSniffer.headerEnd(data) > 0) return data
        }
        return null
    }

    private fun readTlsRecord(input: PushbackInputStream, first: Byte): ByteArray? {
        val header = ByteArray(5)
        header[0] = first
        if (!readFully(input, header, 1, 4)) return null
        val length = ((header[3].toInt() and 0xFF) shl 8) or (header[4].toInt() and 0xFF)
        if (length <= 0 || length > MAX_HTTP_HEAD) return null
        val payload = ByteArray(length)
        if (!readFully(input, payload, 0, length)) return null
        return header + payload
    }

    private fun readFully(input: InputStream, target: ByteArray, offset: Int, length: Int): Boolean {
        var position = offset
        val end = offset + length
        while (position < end) {
            val count = input.read(target, position, end - position)
            if (count < 0) return false
            position += count
        }
        return true
    }

    private fun connect(host: String, port: Int): Socket {
        val socket = Socket()
        socket.tcpNoDelay = true
        socket.keepAlive = true
        socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        socket.soTimeout = 0
        return socket
    }

    private fun parseOriginal(value: String?): HostPort? {
        if (value.isNullOrBlank()) return null
        val index = value.lastIndexOf(':')
        if (index <= 0) return null
        val host = value.substring(0, index).trim('[', ']')
        val port = value.substring(index + 1).toIntOrNull() ?: return null
        return HostPort(host, port)
    }

    private suspend fun removeRules() {
        AccessManager.get(context).runCommand(BackendType.ROOT, CLEANUP_COMMAND)
    }

    private suspend fun cleanupRules() {
        withContext(NonCancellable) {
            runCatching { removeRules() }
        }
    }

    private suspend fun addRules(): ShellResult {
        val access = AccessManager.get(context)
        val v4 = access.runCommand(BackendType.ROOT, addRulesCommand4(uid))
        if (!v4.ok) return v4
        // IPv6 is best effort and must not disable IPv4 capture. Only redirect IPv6
        // when the IPv6 relay really bound.
        if (http6 != null) {
            runCatching { access.runCommand(BackendType.ROOT, addRulesCommand6(uid)) }
        }
        return v4
    }

    private fun addRulesCommand4(uid: Int): String = buildString {
        append("/system/bin/iptables -t nat -N ").append(CHAIN).append(" || exit 1;\n")
        append("/system/bin/iptables -t nat -A ").append(CHAIN)
        append(" -m owner --uid-owner ").append(uid)
        append(" -d 127.0.0.0/8 -j RETURN || exit 1;\n")
        append("/system/bin/iptables -t nat -A ").append(CHAIN)
        append(" -m owner --uid-owner ").append(uid)
        append(" -p tcp -j REDIRECT --to-ports ").append(HTTP_PORT)
        append(" || exit 1;\n")
        append("/system/bin/iptables -t nat -I OUTPUT 1 -j ").append(CHAIN).append(" || exit 1")
    }

    private fun addRulesCommand6(uid: Int): String = buildString {
        append("/system/bin/ip6tables -t nat -N ").append(CHAIN6).append(" 2>/dev/null || exit 1;\n")
        append("/system/bin/ip6tables -t nat -A ").append(CHAIN6)
        append(" -m owner --uid-owner ").append(uid)
        append(" -d ::1/128 -j RETURN || exit 1;\n")
        append("/system/bin/ip6tables -t nat -A ").append(CHAIN6)
        append(" -m owner --uid-owner ").append(uid)
        append(" -p tcp -j REDIRECT --to-ports ").append(HTTP_PORT)
        append(" || exit 1;\n")
        append("/system/bin/ip6tables -t nat -I OUTPUT 1 -j ").append(CHAIN6).append(" || exit 1")
    }

    private fun closeServers() {
        closeQuietly(http4)
        closeQuietly(http6)
        http4 = null
        http6 = null
    }

    private fun closeQuietly(closeable: java.io.Closeable?) {
        try {
            closeable?.close()
        } catch (_: Throwable) {
            // Best effort.
        }
    }

    private data class HostPort(val host: String, val port: Int)

    companion object {
        private const val CHAIN = "SKYLOG_TCP"
        private const val CHAIN6 = "SKYLOG_TCP6"
        private const val HTTP_PORT = 18080
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val INITIAL_TIMEOUT_MS = 15_000
        private const val MAX_HTTP_HEAD = 64 * 1024
        private const val CLEANUP_COMMAND =
            "/system/bin/iptables -t nat -D OUTPUT -j $CHAIN 2>/dev/null; " +
                "/system/bin/iptables -t nat -D OUTPUT -j $CHAIN 2>/dev/null; " +
                "/system/bin/iptables -t nat -F $CHAIN 2>/dev/null; " +
                "/system/bin/iptables -t nat -X $CHAIN 2>/dev/null; " +
                "/system/bin/ip6tables -t nat -D OUTPUT -j $CHAIN6 2>/dev/null; " +
                "/system/bin/ip6tables -t nat -D OUTPUT -j $CHAIN6 2>/dev/null; " +
                "/system/bin/ip6tables -t nat -F $CHAIN6 2>/dev/null; " +
                "/system/bin/ip6tables -t nat -X $CHAIN6 2>/dev/null; " +
                "/system/bin/iptables -t nat -D OUTPUT -j SKYLOG_HTTP 2>/dev/null; " +
                "/system/bin/iptables -t nat -F SKYLOG_HTTP 2>/dev/null; " +
                "/system/bin/iptables -t nat -X SKYLOG_HTTP 2>/dev/null; true"
    }
}

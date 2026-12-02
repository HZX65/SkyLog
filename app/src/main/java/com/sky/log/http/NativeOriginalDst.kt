package com.sky.log.http

import android.os.ParcelFileDescriptor
import java.net.Socket

/**
 * Rust helper for the root path. After iptables REDIRECT, the accepted socket no longer
 * exposes the original destination to Java; SO_ORIGINAL_DST does.
 */
object NativeOriginalDst {

    private val loaded: Boolean = try {
        System.loadLibrary("skylog_native")
        true
    } catch (_: Throwable) {
        false
    }

    private external fun getOriginalDst(fd: Int): String?

    fun lookup(socket: Socket): String? {
        if (!loaded) return null
        return try {
            val descriptor = ParcelFileDescriptor.fromSocket(socket)
            try {
                getOriginalDst(descriptor.fd)?.takeIf { it.isNotBlank() && !it.startsWith("0.0.0.0") }
            } finally {
                // Detach instead of close: the socket still owns the file descriptor.
                try {
                    descriptor.detachFd()
                } catch (_: Throwable) {
                    // Best effort.
                }
            }
        } catch (_: Throwable) {
            null
        }
    }
}

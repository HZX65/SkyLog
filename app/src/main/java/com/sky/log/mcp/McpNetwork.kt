package com.sky.log.mcp

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

enum class McpInterfacePreference {
    AUTO,
    WIFI,
    VPN;

    val label: String
        get() = when (this) {
            AUTO -> "Auto"
            WIFI -> "Wi-Fi / LAN"
            VPN -> "VPN"
        }
}

enum class McpInterfaceKind {
    WIFI,
    VPN,
    CELLULAR,
    OTHER,
}

data class McpAddress(
    val interfaceName: String,
    val address: String,
    val kind: McpInterfaceKind,
)

object McpNetwork {

    fun addresses(): List<McpAddress> {
        val result = ArrayList<McpAddress>()
        try {
            Collections.list(NetworkInterface.getNetworkInterfaces()).forEach { nif ->
                Collections.list(nif.inetAddresses)
                    .filterIsInstance<Inet4Address>()
                    .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress || it.isAnyLocalAddress }
                    .mapNotNull { address -> address.hostAddress?.substringBefore('%') }
                    .forEach { host ->
                        result.add(McpAddress(nif.name, host, kindOf(nif.name)))
                    }
            }
        } catch (_: Throwable) {
            return emptyList()
        }
        return result.sortedBy { priority(it) }
    }

    fun vpnAddresses(): List<McpAddress> = addresses().filter { it.kind == McpInterfaceKind.VPN }

    /**
     * Remote mode exposes exactly one address, chosen by the user's interface preference.
     * Local mode always exposes 127.0.0.1.
     */
    fun preferredAddress(preference: McpInterfacePreference): McpAddress? {
        val all = addresses()
        if (all.isEmpty()) return null
        return when (preference) {
            McpInterfacePreference.AUTO -> all.firstOrNull { it.kind == McpInterfaceKind.WIFI }
                ?: all.firstOrNull { it.kind == McpInterfaceKind.VPN }
                ?: all.first()

            McpInterfacePreference.WIFI -> all.firstOrNull { it.kind == McpInterfaceKind.WIFI }
            McpInterfacePreference.VPN -> all.firstOrNull { it.kind == McpInterfaceKind.VPN }
        }
    }

    fun endpoint(
        mode: McpMode,
        port: Int,
        preference: McpInterfacePreference,
    ): String? {
        val host = when (mode) {
            McpMode.LOCAL -> "127.0.0.1"
            McpMode.REMOTE -> preferredAddress(preference)?.address ?: return null
        }
        return "http://$host:$port/mcp"
    }

    fun baseUrl(
        mode: McpMode,
        port: Int,
        preference: McpInterfacePreference,
    ): String? = endpoint(mode, port, preference)?.removeSuffix("/mcp")

    private fun kindOf(name: String): McpInterfaceKind {
        val lower = name.lowercase()
        return when {
            lower.startsWith("tailscale") || lower.startsWith("tun") ||
                    lower.startsWith("tap") || lower.startsWith("wg") ||
                    lower.startsWith("zt") || lower.startsWith("ppp") -> McpInterfaceKind.VPN
            lower.startsWith("wlan") || lower.startsWith("wifi") ||
                    lower.startsWith("ap") || lower.startsWith("eth") -> McpInterfaceKind.WIFI
            lower.startsWith("rmnet") || lower.startsWith("ccmni") ||
                    lower.startsWith("pdp") || lower.startsWith("wwan") -> McpInterfaceKind.CELLULAR
            else -> McpInterfaceKind.OTHER
        }
    }

    private fun priority(address: McpAddress): Int = when (address.kind) {
        McpInterfaceKind.WIFI -> 0
        McpInterfaceKind.VPN -> 1
        McpInterfaceKind.OTHER -> 2
        McpInterfaceKind.CELLULAR -> 3
    }
}

object McpVpnApps {

    private const val TAILSCALE = "com.tailscale.ipn"
    private const val ZEROTIER = "com.zerotier.one"
    private const val WIREGUARD = "com.wireguard.android"

    fun isInstalled(context: Context, packageName: String): Boolean = try {
        context.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (_: Throwable) {
        false
    }

    fun open(context: Context, packageName: String): Boolean = try {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (_: Throwable) {
        false
    }

    fun openTailscale(context: Context): Boolean =
        open(context, TAILSCALE)

    fun tailscaleInstalled(context: Context): Boolean =
        isInstalled(context, TAILSCALE)

    fun anyVpnAppInstalled(context: Context): Boolean =
        isInstalled(context, TAILSCALE) || isInstalled(context, ZEROTIER) || isInstalled(context, WIREGUARD)

    fun openDownload(context: Context): Boolean = try {
        context.startActivity(
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://tailscale.com/download/android"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (_: Throwable) {
        false
    }
}

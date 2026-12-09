package com.abdownloadmanager.integration.remote

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** MyIDM: who may talk to the remote server (D-036). */
object RemoteAccess {
    private val ipv4Literal = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    /**
     * Only clients on the local network: private IPv4 (10/8, 172.16/12, 192.168/16), link-local, loopback, IPv6 unique
     * local (fc00::/7) and 100.64/10 (shared address space, used by Tailscale-like VPNs). A public address is refused, so a
     * port forward on the router does not open the app to the internet.
     */
    fun isLocalClient(address: String): Boolean {
        val text = address.trim().removePrefix("[").removeSuffix("]").substringBefore('%')
        // only literals: never resolve a name here
        if (!ipv4Literal.matches(text) && !text.contains(':')) return false
        val ip = runCatching { InetAddress.getByName(text) }.getOrNull() ?: return false
        if (ip.isLoopbackAddress || ip.isLinkLocalAddress || ip.isSiteLocalAddress) return true
        val bytes = ip.address
        return when (ip) {
            is Inet4Address -> {
                val first = bytes[0].toInt() and 0xff
                val second = bytes[1].toInt() and 0xff
                first == 100 && second in 64..127
            }

            is Inet6Address -> (bytes[0].toInt() and 0xfe) == 0xfc
            else -> false
        }
    }

    /** compares in constant time; an empty expected token never matches */
    fun tokenMatches(expected: String, received: String?): Boolean {
        if (expected.isEmpty() || received == null) return false
        return MessageDigest.isEqual(expected.toByteArray(), received.toByteArray())
    }

    /** 32 random bytes, URL-safe base64 without padding (43 characters) */
    fun newToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private val virtualAdapterHints = listOf(
        "virtual", "vmware", "vbox", "hyper-v", "vethernet", "wsl", "docker", "loopback", "pseudo", "teredo",
    )

    /**
     * IPv4 addresses of this PC that a phone on the same network can use, the most likely first (Wi-Fi/Ethernet
     * adapters before virtual ones, 192.168.* first).
     */
    fun lanIpv4Addresses(): List<String> {
        val found = mutableListOf<Pair<String, Int>>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull().orEmpty()
        for (nic in interfaces) {
            val usable = runCatching { nic.isUp && !nic.isLoopback && !nic.isPointToPoint }.getOrDefault(false)
            if (!usable) continue
            val label = "${nic.name} ${nic.displayName}".lowercase()
            val virtual = virtualAdapterHints.any { it in label }
            for (address in nic.inetAddresses.toList()) {
                if (address !is Inet4Address || address.isLoopbackAddress || address.isLinkLocalAddress) continue
                val host = address.hostAddress
                if (!isLocalClient(host)) continue
                var rank = if (virtual) 10 else 0
                if (!host.startsWith("192.168.")) rank += 1
                found += host to rank
            }
        }
        return found.sortedBy { it.second }.map { it.first }.distinct()
    }
}

/**
 * Counts failed logins per client address. After [maxFailures] in [windowMillis] the address is refused until the
 * window has passed. Tokens are 256-bit random, so this is only against noise and slow guessing.
 */
class FailedAuthLimiter(
    private val maxFailures: Int = 10,
    private val windowMillis: Long = 10 * 60 * 1000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val failures = HashMap<String, ArrayDeque<Long>>()

    @Synchronized
    fun isBlocked(address: String): Boolean {
        val list = failures[address] ?: return false
        prune(list)
        if (list.isEmpty()) failures.remove(address)
        return list.size >= maxFailures
    }

    @Synchronized
    fun recordFailure(address: String) {
        val list = failures.getOrPut(address) { ArrayDeque() }
        prune(list)
        list.addLast(clock())
        // keep the map small when many addresses fail
        if (failures.size > 1000) failures.keys.take(500).forEach { failures.remove(it) }
    }

    @Synchronized
    fun clear() = failures.clear()

    private fun prune(list: ArrayDeque<Long>) {
        val now = clock()
        while (list.isNotEmpty() && now - list.first() >= windowMillis) list.removeFirst()
    }
}

package io.github.oluengo.mimamori

import java.net.Inet4Address
import java.net.NetworkInterface

object Tailscale {
    /** Tailscale hands out addresses in 100.64.0.0/10. */
    fun isTailscale(address: ByteArray) =
        address.size == 4 && address[0].toInt() == 100 && (address[1].toInt() and 0xc0) == 64

    /**
     * This phone's Tailscale address, or null if Tailscale is off. Some mobile operators use the
     * same range, so only VPN (tun) interfaces count.
     */
    fun address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && it.name.startsWith("tun") }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && isTailscale(it.address) }
            ?.hostAddress
    }.getOrNull()
}

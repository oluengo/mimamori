package io.github.oluengo.mimamori.nostr

/**
 * Relays always with encryption (wss), but for those in private addresses: this phone, the home
 * network and Tailscale, which has its own. An .onion address is encrypted by Tor.
 */
object RelayAddress {
    fun allowed(url: String) = url.startsWith("wss://") || url.startsWith("ws://") && isPrivate(host(url))

    private fun host(url: String): String {
        val place = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        return if (place.startsWith("[")) place.substringAfter('[').substringBefore(']') else place.substringBefore(':')
    }

    fun isPrivate(host: String): Boolean {
        val name = host.lowercase().trimEnd('.')
        if (name == "localhost" || name == "::1" || name.endsWith(".ts.net") || name.endsWith(".onion")) return true
        val parts = name.split('.').map { it.toIntOrNull() ?: return false }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return false
        val (a, b) = parts
        return a == 10 || a == 127 || a == 172 && b in 16..31 || a == 192 && b == 168 || a == 100 && b in 64..127
    }
}

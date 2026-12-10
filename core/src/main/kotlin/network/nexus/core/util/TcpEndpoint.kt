package network.nexus.core.util

/**
 * Endpoint helpers for host:port strings.
 *
 * Accepted forms:
 *  - `192.168.1.5:45678`   (IPv4)
 *  - `host.example.com:45678` (domain)
 *  - `[2001:db8::1]:45678` (IPv6, bracketed — recommended)
 *  - `2001:db8::1:45678`   (bare IPv6 with port suffix; the last colon separates)
 */
object TcpEndpoint {

    private const val IPV6_MIN = 1

    fun parse(value: String): Pair<String, Int>? {
        val text = value.trim()
        if (text.isEmpty()) return null
        if (text.startsWith("[")) {
            val close = text.indexOf(']')
            if (close < 0) return null
            val host = text.substring(1, close)
            if (host.isEmpty()) return null
            val rest = text.substring(close + 1)
            if (!rest.startsWith(":")) return null
            val port = rest.substring(1).toIntOrNull() ?: return null
            if (port !in 1..65535) return null
            return host to port
        }
        val idx = text.lastIndexOf(':')
        if (idx <= 0 || idx == text.length - 1) return null
        val host = text.substring(0, idx)
        val port = text.substring(idx + 1).toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        if (host.isEmpty()) return null
        return host to port
    }

    fun format(host: String, port: Int): String =
        if (host.contains(':') && !host.startsWith("[")) "[$host]:$port" else "$host:$port"

    fun isValid(value: String): Boolean = parse(value) != null
}
package network.nexus.core.util

/** Endpoint helpers for host:port strings. */
object TcpEndpoint {

    fun parse(value: String): Pair<String, Int>? {
        val idx = value.lastIndexOf(':')
        if (idx <= 0 || idx == value.length - 1) return null
        val host = value.substring(0, idx)
        val port = value.substring(idx + 1).toIntOrNull() ?: return null
        if (port <= 0 || port > 65535) return null
        return host to port
    }

    fun format(host: String, port: Int) = "$host:$port"
}

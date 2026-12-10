package network.nexus.core.app

import network.nexus.core.crypto.NexusCrypto

/** Outgoing delivery lifecycle (persisted by the app layer). */
object DeliveryState {
    const val PENDING = 0
    const val SENDING = 1
    const val SENT = 2
    const val DELIVERED = 3
    const val FAILED = 4
}

/** Exponential backoff with jitter for connection/delivery retries. */
object RetryPolicy {
    const val MIN_DELAY_MS = 1_000L
    const val MAX_DELAY_MS = 300_000L
    private val jitter = java.util.Random()

    fun nextDelayMs(attempt: Int): Long {
        if (attempt <= 0) return MIN_DELAY_MS
        val exponential = MIN_DELAY_MS.coerceAtMost(MIN_DELAY_MS shl attempt.coerceAtMost(20))
        val capped = exponential.coerceAtMost(MAX_DELAY_MS)
        // +-10% jitter
        val spread = capped / 10
        val delta = if (spread > 0) (jitter.nextLong() % (spread * 2 + 1)) else 0
        return (capped + delta).coerceAtLeast(MIN_DELAY_MS)
    }

    fun connectionDelayMs(attempt: Int): Long = nextDelayMs(attempt)
}

/** Bounded FIFO of recently seen message ids used for de-duplication. */
class SeenIds(private val capacity: Int = 20_000) {
    private val lock = Any()
    private val order = ArrayDeque<ByteArray>()
    private val set = HashSet<String>()

    fun seen(id: ByteArray): Boolean = synchronized(lock) {
        set.contains(hex(id))
    }

    /** Adds the id and returns false if it was already present. */
    fun add(id: ByteArray): Boolean = synchronized(lock) {
        val key = hex(id)
        if (key in set) return false
        if (order.size >= capacity) {
            val oldest = order.removeFirst()
            set.remove(hex(oldest))
        }
        order.addLast(id.copyOf())
        set.add(key)
        true
    }

    fun clear() = synchronized(lock) {
        order.clear()
        set.clear()
    }

    private fun hex(id: ByteArray): String = NexusCrypto.sha256(id).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
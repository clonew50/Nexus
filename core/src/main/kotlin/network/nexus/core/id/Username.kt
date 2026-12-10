package network.nexus.core.id

/** Username policy (display label; identity is the PeerID). */
object Username {
    const val MIN_LENGTH = 3
    const val MAX_LENGTH = 24
    private val REGEX = Regex("^[a-z0-9][a-z0-9_]{2,23}$")
    private val RESERVED = setOf(
        "nexus", "admin", "system", "root", "support", "help", "official",
        "moderator", "mod", "dev", "test", "anonymous", "unknown", "server", "nx"
    )

    /** Returns the normalized username, or null when policy rejects it. */
    fun normalize(raw: String?): String? {
        if (raw == null) return null
        val value = raw.trim().lowercase()
        if (!REGEX.matches(value)) return null
        if (value in RESERVED) return null
        return value
    }

    fun isReserved(value: String): Boolean = value.trim().lowercase() in RESERVED
}
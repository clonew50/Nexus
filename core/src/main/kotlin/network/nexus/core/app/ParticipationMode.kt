package network.nexus.core.app

/** Participating modes: how aggressively the node keeps the network alive. */
enum class ParticipationMode(val label: String, val scanEnabled: Boolean, val listenEnabled: Boolean) {
    ACTIVE("نشط - بحث مستمر عن الأجهزة المجاورة", true, true),
    BACKGROUND("في الخلفية - اتصالات محفوظة فقط", false, true),
    BATTERY_SAVER("موفر البطارية - اتصال عند الحاجة فقط", false, false),
    OFFLINE("غير متصل - بدون شبكة", false, false);

    fun keepaliveIntervalMs(): Long = when (this) {
        ACTIVE -> 15_000
        BACKGROUND -> 60_000
        BATTERY_SAVER -> 120_000
        OFFLINE -> 0L
    }
}

object ParticipationModeDefaults {
    const val PREF_KEY = "participation_mode"
    val DEFAULT = ParticipationMode.ACTIVE
}
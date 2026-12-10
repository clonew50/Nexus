package com.nexus.android.net.relay

import android.content.Context
import android.util.Log
import com.nexus.android.data.ContactDao
import com.nexus.android.net.ConnectionManager
import network.nexus.core.proto.RecordType
import network.nexus.core.proto.RelayCodec

/**
 * Federated relay: when a direct connection is impossible (CGNAT on both
 * sides), an opt-in volunteer device forwards the ciphertext to the
 * destination. End-to-end protection is untouched — a volunteer only ever sees
 * a destination peerId and bytes it cannot open.
 */
class RelayClient(
    context: Context,
    private val connectionManager: ConnectionManager,
    private val contactDao: ContactDao,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile
    var relayedMessages: Int = 0

    @Volatile
    var relayedBytes: Long = 0

    fun isVolunteer(): Boolean = prefs.getBoolean(KEY_VOLUNTEER, false)

    /** Opt-in: this device forwards records for peers it can reach. */
    fun setVolunteer(on: Boolean) {
        prefs.edit().putBoolean(KEY_VOLUNTEER, on).apply()
    }

    fun advertiseVolunteer(): Boolean = isVolunteer()

    /** Send [envelope] (a full encoded application message) to [destPeerId] via a volunteer. */
    fun sendViaRelay(volunteerPeerId: String, destPeerId: String, envelope: ByteArray): Boolean {
        val payload = RelayCodec.payloadV1(destPeerId, envelope)
        val ok = connectionManager.sendRecord(volunteerPeerId, RecordType.RELAY, payload)
        if (ok) {
            relayedMessages++
            relayedBytes += payload.size
        }
        return ok
    }

    /**
     * Volunteer side: received a RELAY record from [fromPeerId]. Try to deliver
     * it to its destination over our own connection. Returns 0 ok, 1 parse
     * failure, 2 no session to the destination.
     */
    suspend fun handleRelayRecord(fromPeerId: String, payload: ByteArray): Int {
        val parsed = RelayCodec.parse(payload) ?: run {
            Log.w(TAG, "bad relay payload from ${fromPeerId.takeLast(8)}")
            return 1
        }
        val sent = connectionManager.sendRecord(parsed.destPeerId, RecordType.MSG, parsed.inner)
        if (sent) {
            relayedMessages++
            relayedBytes += parsed.inner.size
            return 0
        }
        return 2
    }

    companion object {
        private const val TAG = "Nexus"
        private const val PREFS = "nexus.relay"
        private const val KEY_VOLUNTEER = "relay_enabled"
    }
}
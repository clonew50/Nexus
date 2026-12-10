package com.nexus.android.identity

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import network.nexus.core.crypto.NexusCrypto
import network.nexus.core.id.BackupException
import network.nexus.core.id.BackupVault
import network.nexus.core.id.Identity
import network.nexus.core.id.IdentityFactory
import network.nexus.core.id.IdentitySecrets
import network.nexus.core.id.Invite
import network.nexus.core.id.InviteCodec
import network.nexus.core.id.InviteException
import network.nexus.core.id.Username
import network.nexus.core.util.ByteReader
import network.nexus.core.util.ByteUtils
import network.nexus.core.util.ByteWriter

/** Identity lifecycle state shown by the UI. */
sealed class IdentityState {
    object Loading : IdentityState()
    object NoIdentity : IdentityState()
    data class Ready(val peerId: String, val username: String?, val fingerprint: String) : IdentityState()
}

class IdentityFailure(message: String) : Exception(message)

/**
 * Owns the local identity. Secrets live in process memory for the process
 * lifetime and are persisted only as an Android-Keystore-wrapped blob or as an
 * encrypted user backup (BackupVault).
 */
class IdentityRepository(context: Context) {

    private val vault = AndroidKeyVault(context.applicationContext)
    private val _state = MutableStateFlow<IdentityState>(IdentityState.Loading)
    val state: StateFlow<IdentityState> = _state.asStateFlow()

    @Volatile
    private var secrets: IdentitySecrets? = null

    init {
        // Never let a corrupt/unreadable stored identity kill process start:
        // a launch-time exception here means the app crashes on every open.
        secrets = runCatching { vault.loadWrapped()?.let { restore(it) } }
            .onFailure { android.util.Log.e("IdentityRepository", "stored identity unreadable", it) }
            .getOrNull()
        _state.value = secrets?.let(::ready) ?: IdentityState.NoIdentity
    }

    fun current(): IdentitySecrets? = secrets

    fun sign(data: ByteArray): ByteArray = requireSecrets().sign(data)

    fun requirePeerId(): String = requireSecrets().peerId

    fun requireIdentity(): Identity = requireSecrets().identity

    fun signInvite(addressHint: String? = null): Invite =
        InviteCodec.fromIdentity(requireIdentity(), ::sign, addressHint = addressHint?.takeIf { it.isNotBlank() })

    /** Parses an invite (accepts uri, base64 blob, or raw JSON-ish text). */
    fun parseInvite(text: String): Invite = try {
        InviteCodec.decode(text)
    } catch (e: InviteException) {
        throw IdentityFailure(e.message ?: "invalid invite")
    }

    /** Creates a fresh identity and persists it. */
    fun create(username: String?): IdentitySecrets {
        val newSecrets = IdentityFactory.create(Username.normalize(username))
        persist(newSecrets)
        return newSecrets
    }

    /** Restores an identity from an encrypted backup. */
    fun restoreBackup(password: CharArray, armored: String): IdentitySecrets {
        val restored = try {
            BackupVault.import(password, armored)
        } catch (e: BackupException) {
            throw IdentityFailure(e.message ?: "backup import failed")
        }
        val identity = restored.toIdentity()
        val recovered = IdentitySecrets(identity, restored.ed25519Seed, restored.x25519PrivateKey)
        persist(recovered)
        return recovered
    }

    fun exportBackup(password: CharArray): String {
        val current = requireSecrets()
        return BackupVault.export(current, current.identity.username, password)
    }

    fun rotateUsername(username: String?) {
        val current = requireSecrets()
        val identity = Identity(
            current.peerId,
            Username.normalize(username),
            current.identity.ed25519PublicKey,
            current.identity.x25519PublicKey,
            current.identity.createdAt,
        )
        persist(IdentitySecrets(identity, current.ed25519Seed, current.x25519PrivateKey))
    }

    fun wipeIdentity() {
        secrets?.destroy()
        secrets = null
        vault.clear()
        _state.value = IdentityState.NoIdentity
    }

    private fun persist(value: IdentitySecrets) {
        val record = ByteWriter(96)
        record.u8(1)
        record.raw(value.ed25519Seed)
        record.raw(value.x25519PrivateKey)
        ByteUtils.writeString(record, value.identity.peerId)
        ByteUtils.writeString(record, value.identity.username)
        record.u64(value.identity.createdAt)
        vault.storeWrapped(vault.wrap(record.toByteArray()))
        secrets = value
        _state.value = ready(value)
    }

    private fun restore(wrapped: ByteArray): IdentitySecrets? {
        try {
            val record = vault.unwrap(wrapped) ?: return null
            val reader = ByteReader(record)
            val version = reader.u8()
            if (version != 1) return null
            val seed = reader.take(32)
            val xPriv = reader.take(32)
            val peerId = ByteUtils.readString(reader) ?: return null
            val username = ByteUtils.readString(reader)
            val createdAt = reader.u64()
            if (!network.nexus.core.id.PeerId.isValid(peerId)) return null
            val identity = Identity(
                peerId,
                username,
                NexusCrypto.ed25519PublicKey(seed),
                NexusCrypto.x25519PublicKey(xPriv),
                createdAt,
            )
            return IdentitySecrets(identity, seed, xPriv)
        } catch (e: Exception) {
            android.util.Log.e("IdentityRepository", "restore failed", e)
            return null
        }
    }

    private fun ready(value: IdentitySecrets) = IdentityState.Ready(
        value.peerId, value.identity.username, value.identity.fingerprint
    )

    private fun requireSecrets(): IdentitySecrets =
        secrets ?: throw IdentityFailure("identity not available")
}

private fun network.nexus.core.id.RestoredIdentity.toIdentity(): Identity =
    Identity(
        peerId, username,
        NexusCrypto.ed25519PublicKey(ed25519Seed),
        NexusCrypto.x25519PublicKey(x25519PrivateKey),
        createdAt,
    )
package com.nexus.android.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** A known peer (added from an invite, NSD discovery, or manual address). */
@Entity(tableName = "contacts")
data class ContactEntity(
    @PrimaryKey val peerId: String,
    val username: String?,
    val ed25519PublicKey: ByteArray,
    val x25519PublicKey: ByteArray,
    /** comma separated host:port endpoints, empty when unknown */
    val endpoints: String = "",
    val createdAt: Long,
    val lastSeenAt: Long = 0L,
    val verified: Boolean = false,
) {
    override fun equals(other: Any?): Boolean = other is ContactEntity && other.peerId == peerId
    override fun hashCode(): Int = peerId.hashCode()
}

/** One 1:1 conversation; id is the 16-byte conversation id derived from both peer ids. */
@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: ByteArray,
    val peerId: String,
    val lastMessagePreview: String? = null,
    val updatedAt: Long = 0L,
    val unreadCount: Int = 0,
) {
    override fun equals(other: Any?): Boolean = other is ConversationEntity && other.peerId == peerId
    override fun hashCode(): Int = peerId.hashCode()
}

/** A stored message. Content is encrypted at rest (see [MessageCodec] local vault). */
@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey val id: ByteArray,
    val conversationId: ByteArray,
    val peerId: String,
    @ColumnInfo(name = "message_type") val type: Int,
    val fromMe: Boolean,
    val timestamp: Long,
    val sealedBody: ByteArray,
    val deliveryState: Int,
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0L,
    /** transport payload for outgoing messages (nonce || e2e ciphertext); null for inbound rows */
    val wirePayload: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean = other is MessageEntity && other.id.contentEquals(id)
    override fun hashCode(): Int = id.contentHashCode()
}
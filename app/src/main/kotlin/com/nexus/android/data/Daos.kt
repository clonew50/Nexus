package com.nexus.android.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactDao {

    @Query("SELECT * FROM contacts ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ContactEntity>>

    @Query("SELECT * FROM contacts WHERE peerId = :peerId")
    fun observeOne(peerId: String): Flow<ContactEntity?>

    @Query("SELECT * FROM contacts WHERE peerId = :peerId")
    suspend fun find(peerId: String): ContactEntity?

    @Query("SELECT * FROM contacts WHERE x25519PublicKey = :key")
    suspend fun findByX25519PublicKey(key: ByteArray): ContactEntity?

    @Query("UPDATE contacts SET endpoints = :endpoints, lastSeenAt = :now WHERE peerId = :peerId")
    suspend fun updateEndpoints(peerId: String, endpoints: String, now: Long)

    @Query("SELECT peerId FROM contacts")
    suspend fun allPeerIds(): List<String>

    @Query("SELECT * FROM contacts ORDER BY createdAt DESC")
    suspend fun allList(): List<ContactEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(contact: ContactEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(contacts: List<ContactEntity>)

    @Update
    suspend fun update(contact: ContactEntity)

    @Delete
    suspend fun delete(contact: ContactEntity)

    @Query("DELETE FROM contacts WHERE peerId = :peerId")
    suspend fun deleteById(peerId: String)

    @Query("UPDATE contacts SET lastSeenAt = :now WHERE peerId = :peerId")
    suspend fun touch(peerId: String, now: Long)
}

@Dao
interface ConversationDao {

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE peerId = :peerId")
    suspend fun findByPeerId(peerId: String): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun find(id: ByteArray): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(conversation: ConversationEntity)

    @Update
    suspend fun update(conversation: ConversationEntity)

    @Query("DELETE FROM conversations WHERE peerId = :peerId")
    suspend fun deleteByPeerId(peerId: String)

    @Query("UPDATE conversations SET unreadCount = 0 WHERE peerId = :peerId")
    suspend fun clearUnread(peerId: String)
}

@Dao
interface MessageDao {

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp ASC")
    fun observeConversation(conversationId: ByteArray): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE deliveryState IN (0,1) ORDER BY timestamp ASC")
    fun observePending(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE deliveryState IN (0,1) ORDER BY timestamp ASC")
    suspend fun pending(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun find(id: ByteArray): MessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(message: MessageEntity): Long

    @Query("UPDATE messages SET deliveryState = :state WHERE id = :id")
    suspend fun updateState(id: ByteArray, state: Int)

    @Query("UPDATE messages SET deliveryState = :state, attempts = attempts + 1, nextAttemptAt = :nextAttemptAt WHERE id = :id")
    suspend fun markAttempt(id: ByteArray, state: Int, nextAttemptAt: Long)
}
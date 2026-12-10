package com.nexus.android.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ContactEntity::class, ConversationEntity::class, MessageEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class NexusDatabase : RoomDatabase() {

    abstract fun contactDao(): ContactDao
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao

    companion object {
        @Volatile
        private var instance: NexusDatabase? = null

        fun get(context: Context): NexusDatabase =
            instance ?: synchronized(this) {
                instance ?: build(context).also { instance = it }
            }

        private fun build(context: Context): NexusDatabase =
            Room.databaseBuilder(context.applicationContext, NexusDatabase::class.java, "nexus.db")
                // Local-only device database. Room migrations are added as versions appear;
                // destructive migration is a v1-only fallback so first-run users never crash.
                .fallbackToDestructiveMigration()
                .build()

        /** Clear-all helper used by "reset identity" flows in Settings. */
        fun wipeAll(context: Context) {
            get(context).clearAllTables()
            val f = context.applicationContext.getDatabasePath("nexus.db")
            if (f.exists()) f.delete()
        }
    }
}
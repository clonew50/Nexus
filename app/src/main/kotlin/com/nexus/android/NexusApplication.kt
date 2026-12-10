package com.nexus.android

import android.app.Application
import com.nexus.android.data.NexusDatabase
import com.nexus.android.identity.IdentityRepository
import com.nexus.android.messaging.MessagePipeline
import com.nexus.android.net.ConnectionManager
import network.nexus.core.app.ParticipationMode
import network.nexus.core.app.ParticipationModeDefaults
import android.content.Context

/**
 * Application container. Everything is local: no cloud clients, no analytics,
 * no remote configuration.
 */
class NexusApplication : Application() {

    lateinit var identityRepository: IdentityRepository
        private set
    lateinit var connectionManager: ConnectionManager
        private set
    lateinit var messagePipeline: MessagePipeline
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        val database = NexusDatabase.get(this)
        identityRepository = IdentityRepository(this)
        connectionManager = ConnectionManager(this, identityRepository, database)
        messagePipeline = MessagePipeline(this, identityRepository, connectionManager, database)

        connectionManager.participationMode = loadParticipationMode(this)
        if (identityRepository.state.value is com.nexus.android.identity.IdentityState.Ready) {
            connectionManager.startListening()
        }
    }

    override fun onTerminate() {
        connectionManager.shutdown()
        super.onTerminate()
    }

    companion object {
        @Volatile
        private var instance: NexusApplication? = null

        fun from(context: Context): NexusApplication =
            instance ?: (context.applicationContext as? NexusApplication)
            ?: error("NexusApplication not attached")

        fun loadParticipationMode(context: Context): ParticipationMode {
            val prefs = context.getSharedPreferences(PARTICIPATION_PREFS, Context.MODE_PRIVATE)
            val name = prefs.getString(ParticipationModeDefaults.PREF_KEY, ParticipationModeDefaults.DEFAULT.name)
            return runCatching { ParticipationMode.valueOf(name ?: ParticipationModeDefaults.DEFAULT.name) }
                .getOrDefault(ParticipationModeDefaults.DEFAULT)
        }

        fun saveParticipationMode(context: Context, mode: ParticipationMode) {
            context.getSharedPreferences(PARTICIPATION_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(ParticipationModeDefaults.PREF_KEY, mode.name)
                .apply()
        }

        private const val PARTICIPATION_PREFS = "nexus.settings"
    }
}
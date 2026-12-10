package com.nexus.android

import android.app.Application
import android.content.Context
import android.util.Log
import com.nexus.android.data.NexusDatabase
import com.nexus.android.identity.IdentityRepository
import com.nexus.android.identity.IdentityState
import com.nexus.android.messaging.MessagePipeline
import com.nexus.android.net.ConnectionManager
import network.nexus.core.app.ParticipationMode
import network.nexus.core.app.ParticipationModeDefaults

/**
 * Application container. Everything is local: no cloud clients, no analytics,
 * no remote configuration. Each subsystem is initialised in isolation so a
 * single failure can never prevent the UI (and its diagnostics) from starting.
 */
class NexusApplication : Application() {

    lateinit var identityRepository: IdentityRepository
        private set
    lateinit var connectionManager: ConnectionManager
        private set
    lateinit var messagePipeline: MessagePipeline
        private set

    /** True once identityRepository + connectionManager + pipeline are usable. */
    val containerReady: Boolean
        get() = ::identityRepository.isInitialized && ::connectionManager.isInitialized && ::messagePipeline.isInitialized

    override fun onCreate() {
        super.onCreate()
        instance = this
        runCatching { com.nexus.android.net.CrashReporter.install(this) }
        initContainer()
    }

    private fun initContainer() {
        val database = runCatching { NexusDatabase.get(this) }.getOrNull()
        val identity = runCatching { IdentityRepository(this) }.getOrNull()
        if (database == null || identity == null) {
            Log.e(TAG, "container init failed (database=${database != null}, identity=${identity != null})")
            containerError = "Database/identity layer failed to start: db=${database != null}, identity=${identity != null}"
            return
        }
        identityRepository = identity
        runCatching {
            connectionManager = ConnectionManager(this, identity, database)
            messagePipeline = MessagePipeline(this, identity, connectionManager, database)
            connectionManager.participationMode = loadParticipationMode(this)
            if (identity.state.value is IdentityState.Ready) {
                connectionManager.startListening()
            }
        }.onFailure { error ->
            Log.e(TAG, "network/messaging layer failed to start", error)
            containerError = error.stackTraceToString()
        }
    }

    val proximityTransports by lazy { com.nexus.android.net.proximity.ProximityTransports(applicationContext) }

    override fun onTerminate() {
        if (::connectionManager.isInitialized) connectionManager.shutdown()
        runCatching { proximityTransports.stopAll() }
        super.onTerminate()
    }

    companion object {
        private const val TAG = "Nexus"
        private const val PARTICIPATION_PREFS = "nexus.settings"
        private const val PROXIMITY_PREFS = "nexus.proximity"
        private const val PROXIMITY_KEY = "proximity_enabled"

        fun isProximityEnabled(context: Context): Boolean =
            context.getSharedPreferences(PROXIMITY_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PROXIMITY_KEY, false)

        fun setProximityEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PROXIMITY_PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(PROXIMITY_KEY, enabled).apply()
        }

        @Volatile
        private var instance: NexusApplication? = null

        /** Non-fatal container problem, surfaced by MainActivity as a diagnostic screen. */
        @Volatile
        var containerError: String? = null
            private set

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
    }
}
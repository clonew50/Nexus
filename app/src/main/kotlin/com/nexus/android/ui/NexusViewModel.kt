package com.nexus.android.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nexus.android.NexusApplication
import com.nexus.android.data.NexusDatabase
import com.nexus.android.identity.IdentityFailure
import com.nexus.android.messaging.ConversationView
import com.nexus.android.messaging.MessagePipeline
import com.nexus.android.messaging.MessageView
import network.nexus.core.app.ParticipationMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Single view model backing every screen; all data is device-local. */
@OptIn(ExperimentalCoroutinesApi::class)
class NexusViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as NexusApplication
    private val database = NexusDatabase.get(application)

    val identityState = app.identityRepository.state
    val stats = app.connectionManager.stats
    val participationMode = MutableStateFlow(app.connectionManager.participationMode)

    // ---------- proximity transports (stage B) ----------

    val proximityEnabled = MutableStateFlow(
        NexusApplication.isProximityEnabled(getApplication())
    )

    val proximityPeers: StateFlow<Int> = app.proximityTransports.discovered
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun setProximityEnabled(on: Boolean) {
        if (on && !proximityPermissionsGranted()) {
            // Without the runtime grants (API33+) Wi-Fi Direct + BT discovery cannot run.
            // The toggle stays OFF so the UI reflects the real state.
            NexusApplication.setProximityEnabled(getApplication(), false)
            proximityEnabled.value = false
            info.value = "يحتاج صلاحيات الجهاز القريب (واي-فاي مباشر/بلوتوث) من إعدادات النظام"
            return
        }
        NexusApplication.setProximityEnabled(getApplication(), on)
        proximityEnabled.value = on
        val transports = app.proximityTransports
        viewModelScope.launch {
            runCatching { if (on) transports.startAll() else transports.stopAll() }
        }
        info.value = if (on) {
            "تم تشغيل البحث المحلي (واي-فاي مباشر + بلوتوث)"
        } else {
            "تم إيقاف البحث المحلي"
        }
    }

    /** True when every permission needed by both proximity transports is granted. */
    fun proximityPermissionsGranted(): Boolean {
        val context = getApplication<Application>()
        val needed = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            listOf(
                android.Manifest.permission.NEARBY_WIFI_DEVICES,
                android.Manifest.permission.BLUETOOTH_CONNECT,
                android.Manifest.permission.BLUETOOTH_SCAN,
            )
        } else {
            listOf(
                android.Manifest.permission.ACCESS_FINE_LOCATION,
                android.Manifest.permission.BLUETOOTH,
                android.Manifest.permission.BLUETOOTH_ADMIN,
            )
        }
        return needed.all { permission ->
            androidx.core.content.ContextCompat.checkSelfPermission(context, permission) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }

    // ---------- federated relay (stage C) ----------

    val relayVolunteer = MutableStateFlow(app.connectionManager.relayVolunteerEnabled())

    fun setRelayVolunteer(on: Boolean) {
        app.connectionManager.setRelayVolunteer(on)
        relayVolunteer.value = on
        info.value = if (on) {
            "تطوع التوجيه مفعّل — جهازك قد يساعد الآخرين (استهلاك بيانات/بطارية)"
        } else {
            "تم إيقاف تطوع التوجيه"
        }
    }

    val conversations: StateFlow<List<ConversationView>> =
        app.messagePipeline.conversations()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val contacts: StateFlow<List<com.nexus.android.data.ContactEntity>> =
        database.contactDao().observeAll()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val selectedPeer = MutableStateFlow<String?>(null)

    val messages: StateFlow<List<MessageView>> =
        selectedPeer
            .flatMapLatest { peerId ->
                if (peerId == null) MutableStateFlow(emptyList())
                else app.messagePipeline.messages(conversationIdFor(peerId))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val message: MutableStateFlow<String> = MutableStateFlow("")
    val error = MutableStateFlow<String?>(null)
    val info = MutableStateFlow<String?>(null)
    val backupText = MutableStateFlow<String?>(null)

    fun selectConversation(peerId: String?) {
        selectedPeer.value = peerId
        if (peerId != null) {
            viewModelScope.launch { app.messagePipeline.markRead(peerId) }
        }
    }

    fun conversationIdFor(peerId: String): ByteArray =
        network.nexus.core.proto.MessageCodec.conversationIdFor(app.identityRepository.requirePeerId(), peerId)

    suspend fun conversationIdForSuspend(peerId: String): ByteArray = conversationIdFor(peerId)

    // ---------- identity ----------

    fun createIdentity(username: String) {
        viewModelScope.launch {
            runCatching { app.identityRepository.create(username) }
                .onFailure { error.value = it.message }
        }
    }

    fun restoreBackup(password: String, armored: String) {
        viewModelScope.launch {
            runCatching { app.identityRepository.restoreBackup(password.toCharArray(), armored) }
                .onSuccess { info.value = "تمت استعادة الهوية" }
                .onFailure { error.value = (it as? IdentityFailure)?.message ?: it.message }
        }
    }

    fun exportBackup(password: String) {
        viewModelScope.launch {
            if (password.length < 8) {
                error.value = "كلمة المرور قصيرة (8 أحرف على الأقل)"
                return@launch
            }
            runCatching { app.identityRepository.exportBackup(password.toCharArray()) }
                .onSuccess { backupText.value = it }
                .onFailure { error.value = it.message }
        }
    }

    fun inviteUri(): String? {
        val hint = getApplication<Application>()
            .getSharedPreferences("nexus.settings", android.content.Context.MODE_PRIVATE)
            .getString(InviteHintPrefs.KEY, null)
            ?.takeIf { it.isNotBlank() }
        val invite = app.identityRepository.signInvite(hint) ?: return null
        return network.nexus.core.id.InviteCodec.toUri(invite)
    }

    /** Persists the address (host:port) embedded in this device's invites. */
    fun setInviteHint(hint: String) {
        val clean = hint.trim()
        if (clean.isNotEmpty() && network.nexus.core.util.TcpEndpoint.parse(clean) == null) {
            error.value = "عنوان غير صالح — الشكل host:port أو [v6]:port"
            return
        }
        getApplication<Application>()
            .getSharedPreferences("nexus.settings", android.content.Context.MODE_PRIVATE)
            .edit()
            .putString(InviteHintPrefs.KEY, clean)
            .apply()
        info.value = if (clean.isEmpty()) "تم إلغاء عنوان الدعوة" else "تم حفظ عنوان الدعوة"
    }

    fun inviteHint(): String = getApplication<Application>()
        .getSharedPreferences("nexus.settings", android.content.Context.MODE_PRIVATE)
        .getString(InviteHintPrefs.KEY, "") ?: ""

    private object InviteHintPrefs {
        const val KEY = "invite_address_hint"
    }

    fun wipeIdentity() {
        app.identityRepository.wipeIdentity()
        selectedPeer.value = null
    }

    fun rotateUsername(username: String?) {
        runCatching { app.identityRepository.rotateUsername(username) }
            .onFailure { error.value = it.message }
    }

    // ---------- contacts / messaging ----------

    fun addContact(paste: String, endpoint: String) {
        viewModelScope.launch {
            runCatching {
                val invite = app.identityRepository.parseInvite(paste)
                val target = endpoint.ifBlank { invite.addressHint ?: "" }
                app.messagePipeline.addContactFromInvite(invite, target.ifBlank { null })
            }
                .onSuccess { info.value = "تمت إضافة ${it.getOrNull()?.takeLast(8)}" }
                .onFailure { error.value = it.message }
        }
    }

    fun sendText(text: String) {
        val peerId = selectedPeer.value ?: return
        if (text.isBlank()) return
        viewModelScope.launch {
            runCatching { app.messagePipeline.sendText(peerId, text) }
                .onFailure { error.value = it.message }
        }
        message.value = ""
    }

    fun connectNow(peerId: String) = app.connectionManager.connectNow(peerId)

    fun connected(peerId: String): Boolean = app.connectionManager.isConnected(peerId)

    fun removeContact(peerId: String) {
        viewModelScope.launch { app.messagePipeline.removeContact(peerId) }
    }

    // ---------- settings ----------

    fun setParticipationMode(mode: ParticipationMode) {
        app.connectionManager.participationMode = mode
        participationMode.value = mode
        NexusApplication.saveParticipationMode(getApplication(), mode)
        when (mode) {
            ParticipationMode.OFFLINE -> app.connectionManager.stopListening()
            ParticipationMode.ACTIVE, ParticipationMode.BACKGROUND -> app.connectionManager.startListening()
            ParticipationMode.BATTERY_SAVER -> app.connectionManager.stopListening()
        }
    }

    fun consumeError() { error.value = null }
    fun consumeInfo() { info.value = null }
}
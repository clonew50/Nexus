package com.nexus.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import android.content.Intent
import android.widget.Toast
import com.nexus.android.MainActivity
import com.nexus.android.identity.IdentityState
import network.nexus.core.app.ParticipationMode
import com.nexus.android.ui.screens.ChatScreen
import com.nexus.android.ui.screens.ContactsScreen
import com.nexus.android.ui.screens.HomeScreen
import com.nexus.android.ui.screens.NetworkScreen
import com.nexus.android.ui.screens.OnboardingScreen
import com.nexus.android.ui.screens.ProfileScreen
import com.nexus.android.ui.screens.SettingsScreen

/**
 * Root UI: onboarding gate, then a 5-tab shell (conversations, contacts,
 * network, identity, settings) with a full-screen chat.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NexusApp(vm: NexusViewModel) {
    val snackbarHostState = remember { SnackbarHostState() }
    val error by vm.error.collectAsState()
    val info by vm.info.collectAsState()

    LaunchedEffect(error) {
        error?.let {
            snackbarHostState.showSnackbar(it)
            vm.consumeError()
        }
    }
    LaunchedEffect(info) {
        info?.let {
            snackbarHostState.showSnackbar(it)
            vm.consumeInfo()
        }
    }

    val identity by vm.identityState.collectAsState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    // Gate: if the previous launch crashed fatally, show the stored trace first.
    var crashTrace by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        crashTrace = com.nexus.android.net.CrashReporter.readLast(context)
    }
    crashTrace?.let { trace ->
        CrashGateScreen(
            trace = trace,
            onDismiss = {
                com.nexus.android.net.CrashReporter.clearLast(context)
                crashTrace = null
            },
            onShare = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, trace)
                }
                context.startActivity(Intent.createChooser(send, "إرسال سجل الانهيار"))
            },
            onCopy = {
                clipboard.setText(AnnotatedString(trace))
                Toast.makeText(context, "تم نسخ السجل", Toast.LENGTH_SHORT).show()
            },
        )
        return
    }

    when (identity) {
        is IdentityState.Loading -> Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator(modifier = Modifier.padding(top = 48.dp))
        }

        is IdentityState.NoIdentity -> OnboardingScreen(
            onCreate = { username -> vm.createIdentity(username) },
            onRestore = { password, armored -> vm.restoreBackup(password, armored) },
        )

        is IdentityState.Ready -> ReadyShell(
            vm = vm,
            identity = identity as IdentityState.Ready,
            snackbar = snackbarHostState,
            onCopyInvite = { uri ->
                clipboard.setText(AnnotatedString(uri))
                Toast.makeText(context, "تم نسخ الدعوة", Toast.LENGTH_SHORT).show()
            },
        )

        else -> Unit
    }
}

private data class TabSpec(val label: String, val icon: ImageVector)

/**
 * Shown right after a fatal launch: the stored stack trace with copy / share /
 * continue actions. Dismiss deletes the trace file.
 */
@Composable
private fun CrashGateScreen(
    trace: String,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onCopy: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.Top,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = "سجل الانهيار السابق",
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = "حدث انهيار في التشغيل السابق. انسخ النص وأرسله، أو تابع عادياً.",
            modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = trace,
            modifier = Modifier.padding(bottom = 16.dp),
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onCopy) { Text("نسخ") }
            Button(onClick = onShare) { Text("مشاركة") }
            Button(onClick = onDismiss) { Text("متابعة") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReadyShell(
    vm: NexusViewModel,
    identity: IdentityState.Ready,
    snackbar: SnackbarHostState,
    onCopyInvite: (String) -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    var openPeer by remember { mutableStateOf<String?>(null) }
    var pasteText by remember { mutableStateOf("") }
    var endpointText by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        MainActivity.inviteHandoff?.let { handoff ->
            pasteText = handoff
            tab = 1
            MainActivity.inviteHandoff = null
        }
    }

    val conversations by vm.conversations.collectAsState()
    val contacts by vm.contacts.collectAsState()
    val stats by vm.stats.collectAsState()
    val messages by vm.messages.collectAsState()
    val mode by vm.participationMode.collectAsState()
    val proximityEnabled by vm.proximityEnabled.collectAsState()
    val proximityPeers by vm.proximityPeers.collectAsState()
    val relayVolunteer by vm.relayVolunteer.collectAsState()

    val connectedPeerIds: Set<String> = remember(stats.connectedPeers, contacts.size) {
        contacts.mapNotNull { contact ->
            contact.peerId.takeIf { vm.connected(it) }
        }.toSet()
    }
    val inviteUri = remember(identity.peerId) { vm.inviteUri() ?: identity.peerId }
    val inviteHint = remember { vm.inviteHint() }
    val tabs = listOf(
        TabSpec("المحادثات", Icons.Filled.Insights),
        TabSpec("الأصدقاء", Icons.Filled.Group),
        TabSpec("الشبكة", Icons.Filled.Insights),
        TabSpec("الهوية", Icons.Filled.Person),
        TabSpec("الإعدادات", Icons.Filled.Settings),
    )

    if (openPeer != null) {
        val peerId = openPeer!!
        val contact = contacts.firstOrNull { it.peerId == peerId }
        ChatScreen(
            peerLabel = contact?.username ?: peerId.takeLast(8),
            messages = messages,
            connected = vm.connected(peerId),
            draft = draft,
            onDraftChange = { draft = it },
            onSend = {
                vm.sendText(draft)
                draft = ""
            },
            onBack = { openPeer = null },
            onConnect = { vm.connectNow(peerId) },
        )
        return
    }

    if (scanning) {
        QrScanScreen(
            onDecoded = { text ->
                scanning = false
                pasteText = text
                tab = 1
            },
            onClose = { scanning = false },
        )
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, spec ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index },
                        icon = { Icon(spec.icon, contentDescription = spec.label) },
                        label = { Text(spec.label) },
                    )
                }
            }
        },
    ) { padding ->
        when (tab) {
            0 -> HomeScreen(
                conversations = conversations,
                connectedPeers = stats.connectedPeers,
                onOpen = { peerId ->
                    vm.selectConversation(peerId)
                    openPeer = peerId
                },
                onAddContact = { tab = 1 },
            )

            1 -> ContactsScreen(
                contacts = contacts,
                connectedPeerIds = connectedPeerIds,
                inviteUri = inviteUri,
                pasteText = pasteText,
                endpointText = endpointText,
                onPasteChange = { pasteText = it },
                onEndpointChange = { endpointText = it },
                onAddContact = {
                    vm.addContact(pasteText, endpointText)
                    pasteText = ""
                    endpointText = ""
                },
                onScan = { scanning = true },
                onOpenChat = { peerId ->
                    vm.selectConversation(peerId)
                    openPeer = peerId
                },
                onConnect = vm::connectNow,
                onRemove = vm::removeContact,
            )

            2 -> NetworkScreen(
                onBack = { tab = 0 },
                connectedPeers = stats.connectedPeers,
                discovered = stats.discoveredPeers,
                bytesSent = stats.bytesSent,
                bytesReceived = stats.bytesReceived,
                messagesSent = stats.messagesSent,
                messagesReceived = stats.messagesReceived,
                listening = stats.listening,
                lastError = stats.lastError,
            )

            3 -> ProfileScreen(
                identity = identity,
                inviteUri = inviteUri,
                backupText = vm.backupText.collectAsState().value,
                onExportBackup = vm::exportBackup,
                onWipe = {
                    vm.wipeIdentity()
                },
                onBack = { tab = 0 },
            )

            4 -> SettingsScreen(
                mode = mode,
                onModeChange = vm::setParticipationMode,
                onBack = { tab = 0 },
                inviteHint = inviteHint,
                onInviteHintChange = vm::setInviteHint,
                proximityEnabled = proximityEnabled,
                onProximityToggle = vm::setProximityEnabled,
                proximityPeers = proximityPeers,
                relayVolunteer = relayVolunteer,
                onRelayToggle = vm::setRelayVolunteer,
            )
        }
    }
}
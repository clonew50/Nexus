package com.nexus.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.remember
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nexus.android.data.ContactEntity
import network.nexus.core.util.TcpEndpoint

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsScreen(
    contacts: List<ContactEntity>,
    connectedPeerIds: Set<String>,
    inviteUri: String,
    pasteText: String,
    endpointText: String,
    onPasteChange: (String) -> Unit,
    onEndpointChange: (String) -> Unit,
    onAddContact: () -> Unit,
    onScan: () -> Unit,
    onOpenChat: (String) -> Unit,
    onConnect: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("الأصدقاء") },
                actions = {
                    IconButton(onClick = onScan) {
                        Icon(Icons.Filled.QrCodeScanner, contentDescription = "مسح")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("رمز الدعوة الخاص بي", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = inviteUri,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onScan, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.QrCode, contentDescription = null)
                        Spacer(Modifier.height(4.dp))
                        Text("مسح دعوة صديق", modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("إضافة بلصق نص الدعوة", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = pasteText,
                onValueChange = onPasteChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("nexus://i/…") },
                minLines = 2,
            )
            val endpointIsValid = remember(endpointText) { parseEndpoint(endpointText) != null }
            OutlinedTextField(
                value = endpointText,
                onValueChange = onEndpointChange,
                enabled = true,
                isError = !endpointIsValid,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("عنوان اختياري (host:port) — يُملأ تلقائياً من الدعوة أو يُكتشف محلياً") },
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = onAddContact, enabled = pasteText.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text("إضافة صديق")
            }
            Divider(modifier = Modifier.padding(vertical = 12.dp))
            Text("قائمة الأصدقاء", style = MaterialTheme.typography.titleSmall)
            if (contacts.isEmpty()) {
                Text(
                    "لا يوجد أصدقاء بعد",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(contacts, key = { it.peerId }) { contact ->
                        ContactRow(
                            contact = contact,
                            connected = contact.peerId in connectedPeerIds,
                            onOpenChat = { onOpenChat(contact.peerId) },
                            onConnect = { onConnect(contact.peerId) },
                            onRemove = { onRemove(contact.peerId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactRow(
    contact: ContactEntity,
    connected: Boolean,
    onOpenChat: () -> Unit,
    onConnect: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(contact.username ?: contact.peerId.takeLast(8), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = contact.endpoints.ifBlank { "يُكتشف عبر الشبكة المحلية" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = if (connected) "متصل" else "غير متصل",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (connected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onOpenChat) { Text("محادثة") }
            if (!connected) {
                TextButton(onClick = onConnect) { Text("اتصال") }
            }
            TextButton(onClick = onRemove) {
                Text("حذف", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** Parses a pasted endpoint field; null when invalid. */
fun parseEndpoint(text: String): String? {
    if (text.isBlank()) return ""
    return text.trim().takeIf { TcpEndpoint.parse(it) != null }
}
package com.nexus.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexus.android.identity.IdentityState
import com.nexus.android.ui.QrImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    identity: IdentityState.Ready?,
    inviteUri: String,
    backupText: String?,
    onExportBackup: (String) -> Unit,
    onWipe: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(topBar = { TopAppBar(title = { Text("الهوية") }) }) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.Top,
        ) {
            if (identity == null) {
                Text("لا توجد هوية بعد")
                return@Column
            }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    QrImage(text = inviteUri, size = 360, modifier = Modifier.fillMaxWidth(0.7f))
                    Spacer(Modifier.height(8.dp))
                    Text("رمز الدعوة — شاركه عبر QR أو نصاً", style = MaterialTheme.typography.labelSmall)
                }
            }
            Spacer(Modifier.height(12.dp))
            LabeledValue("معرف النظير (PeerID)", identity.peerId)
            LabeledValue("اسم المستخدم", identity.username ?: "بدون")
            LabeledValue("البصمة", identity.fingerprint)
            Divider(modifier = Modifier.padding(vertical = 12.dp))

            Text("نسخة احتياطية مشفّرة", style = MaterialTheme.typography.titleSmall)
            Text(
                "تشفّر المفاتيح الخاصة بكلمة مرور عبر PBKDF2 + ChaCha20-Poly1305 قبل حفظها.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            BackupExport(onExport = onExportBackup, backupText = backupText)

            Divider(modifier = Modifier.padding(vertical = 12.dp))
            OutlinedButton(onClick = onWipe, modifier = Modifier.fillMaxWidth()) {
                Text("حذف الهوية من هذا الجهاز", color = MaterialTheme.colorScheme.error)
            }
            Text(
                "لا يمكن استعادتها بدون نسخة احتياطية.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("رجوع") }
        }
    }
}

@Composable
private fun BackupExport(onExport: (String) -> Unit, backupText: String?) {
    var password by remember { mutableStateOf("") }
    OutlinedTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text("كلمة مرور النسخة (8+ أحرف)") },
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(8.dp))
    Button(onClick = { onExport(password) }, enabled = password.length >= 8, modifier = Modifier.fillMaxWidth()) {
        Text("تصدير")
    }
    if (backupText != null) {
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = backupText,
            onValueChange = {},
            readOnly = true,
            label = { Text("انسخ النص التالي واحفظه بعيداً") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 4,
            maxLines = 6,
        )
    }
}

@Composable
fun LabeledValue(label: String, value: String) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkScreen(
    onBack: () -> Unit,
    connectedPeers: Int,
    discovered: Int,
    bytesSent: Long,
    bytesReceived: Long,
    messagesSent: Int,
    messagesReceived: Int,
    listening: Boolean,
    lastError: String?,
) {
    Scaffold(topBar = { TopAppBar(title = { Text("الشبكة") }) }) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(16.dp),
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        StatBox("أنت", listOf("النظير", "لا حساب", "0 relay", "0 STUN"))
                        StatBox("الاتصالات", listOf("مباشرة: $connectedPeers", "مكتشف: $discovered"))
                        StatBox("الحالة", listOf(if (listening) "المنفذ مفتوح" else "متوقف"))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    StatBox("الرسائل", listOf("مُرسل: $messagesSent", "مستلم: $messagesReceived"))
                    Spacer(Modifier.height(8.dp))
                    StatBox("البيانات", listOf("صادر: ${fmtBytes(bytesSent)}", "وارد: ${fmtBytes(bytesReceived)}"))
                }
            }
            Spacer(Modifier.height(12.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("نهج الاتصال", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "• TCP مباشر فقط عبر منفذ 45678 (NSD للاكتشاف المحلي).\n" +
                            "• تشفير النقل: Noise-XX-inspired + ChaCha20-Poly1305.\n" +
                            "• الرسائل مؤمَّة-side-to-side ومخزّنة مشفّرة.\n" +
                            "• عند تعذّر الاتصال المباشر: الطابور على الجهاز.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (lastError != null) {
                Spacer(Modifier.height(12.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("آخر حدث", style = MaterialTheme.typography.titleSmall)
                        Text(lastError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("رجوع") }
        }
    }
}

@Composable
private fun StatBox(title: String, lines: List<String>) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall)
        lines.forEach { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun fmtBytes(v: Long): String = when {
    v >= 1_000_000_000 -> "%.1f غ.ب".format(v / 1_000_000_000.0)
    v >= 1_000_000 -> "%.1f م.ب".format(v / 1_000_000.0)
    v >= 1_000 -> "%.1f ك.ب".format(v / 1_000.0)
    else -> "$v بايت"
}
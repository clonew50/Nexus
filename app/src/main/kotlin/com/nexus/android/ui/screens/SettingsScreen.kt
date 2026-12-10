package com.nexus.android.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import network.nexus.core.app.ParticipationMode
import network.nexus.core.util.TcpEndpoint

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    mode: ParticipationMode,
    onModeChange: (ParticipationMode) -> Unit,
    onBack: () -> Unit,
    inviteHint: String = "",
    onInviteHintChange: (String) -> Unit = {},
    proximityEnabled: Boolean = false,
    onProximityToggle: (Boolean) -> Unit = {},
    proximityPeers: Int = 0,
    relayVolunteer: Boolean = false,
    onRelayToggle: (Boolean) -> Unit = {},
) {
    Scaffold(topBar = { TopAppBar(title = { Text("الإعدادات") }) }) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text("نمط المشاركة في الشبكة", style = MaterialTheme.typography.titleSmall)
            Text(
                "تحدد هذه الخيارات كيف يحافظ جهازك على الاتصالات المباشرة.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            ParticipationMode.values().forEach { option ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = option == mode) { onModeChange(option) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = option == mode, onClick = { onModeChange(option) })
                    Spacer(Modifier.height(8.dp))
                    Column {
                        Text(option.label, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            participationHint(option),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Divider(modifier = Modifier.padding(vertical = 12.dp))

            var hint by remember(inviteHint) { mutableStateOf(inviteHint) }
            Text("عنوان جهازك في الدعوات", style = MaterialTheme.typography.titleSmall)
            Text(
                "اختياري. املأه إذا كان جهازك قابلاً للوصول من شبكة أخرى (IP ثابت أو خدمة " +
                    "اسم نطاق، مع توجيه المنفذ 45678 إليه). ستُضاف المعلومات تلقائياً إلى " +
                    "دعوة الـ QR فيتصل صديقك مباشرة بدون نفس الواي-فاي.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = hint,
                onValueChange = { hint = it },
                label = { Text("host:port (مثال: 203.0.113.7:45678)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                isError = hint.isNotBlank() && TcpEndpoint.parse(hint) == null,
            )
            TextButton(
                onClick = { onInviteHintChange(hint.trim()) },
                enabled = hint.trim() != (inviteHint.ifBlank { "" }),
            ) { Text("حفظ العنوان") }

            Divider(modifier = Modifier.padding(vertical = 12.dp))

            Text("كيفية الوصول من أي شبكة", style = MaterialTheme.typography.titleSmall)
            ProximityToggleRow(
                proximityEnabled = proximityEnabled,
                proximityPeers = proximityPeers,
                onProximityToggle = onProximityToggle,
            )
            Spacer(Modifier.height(8.dp))
            RelayToggleRow(
                relayVolunteer = relayVolunteer,
                onRelayToggle = onRelayToggle,
            )

            Divider(modifier = Modifier.padding(vertical = 12.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("عن نكسس", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Nexus 0.1.0-mvp — رسائل ندّية مباشرة دون خوادم. الهوية محلية، " +
                            "المفاتيح محفوظة في Android Keystore، والرسائل مشفّرة من الطرف إلى الطرف.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun participationHint(mode: ParticipationMode): String = when (mode) {
    ParticipationMode.ACTIVE -> "يبحث عن الأجهزة المجاورة ويحافظ على الاتصالات"
    ParticipationMode.BACKGROUND -> "يحافظ على الاتصالات فقط بدون بحث نشط"
    ParticipationMode.BATTERY_SAVER -> "يفتح الاتصال عند الحاجة فقط"
    ParticipationMode.OFFLINE -> "إيقاف كامل للشبكة المحلية"
}

/** Stage B: nearby-only discovery (Wi-Fi Direct + Bluetooth) — no router needed. */
@Composable
private fun ProximityToggleRow(
    proximityEnabled: Boolean,
    proximityPeers: Int,
    onProximityToggle: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "بحث بالأجهزة القريبة (واي-فاي مباشر + بلوتوث)",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = proximityEnabled, onCheckedChange = onProximityToggle)
        }
        Text(
            "يكتشف الأجهزة القريبة بدون أي راوتر أو إنترنت — يعمل في أي مكان " +
                "ضمن مدى ~100 متر (واي-فاي مباشر) أو ~10 أمتار (بلوتوث). " +
                "لا يُستخدم للإرسال بعيد المدى.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (proximityEnabled) {
            Text(
                if (proximityPeers > 0) "أجهزة قريبة مكتشفة: $proximityPeers" else "لا توجد أجهزة قريبة الآن",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Stage C: opt-in federation so CGNAT peers can still reach each other. */
@Composable
private fun RelayToggleRow(relayVolunteer: Boolean, onRelayToggle: (Boolean) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "تطوع التوجيه (شبكة موسّعة)",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = relayVolunteer, onCheckedChange = onRelayToggle)
        }
        Text(
            "عند تشغيله قد يمرّ عبر جهازك ترحيل مشفّر لآخرين لا يستطيعون الاتصال " +
                "مباشرةً (شبكات الجوال خلف CGNAT). أنت لا ترى أي محتوى — التوجيه " +
                "يحدث داخل الجلسة المشفّرة نفسها، والسجلات لا تُحفظ.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
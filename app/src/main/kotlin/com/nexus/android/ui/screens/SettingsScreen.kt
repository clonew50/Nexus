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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import network.nexus.core.app.ParticipationMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    mode: ParticipationMode,
    onModeChange: (ParticipationMode) -> Unit,
    onBack: () -> Unit,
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
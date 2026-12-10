package com.nexus.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.nexus.android.net.ConnectionService
import com.nexus.android.net.CrashReporter
import network.nexus.core.app.ParticipationMode
import com.nexus.android.ui.NexusApp
import com.nexus.android.ui.NexusViewModel
import com.nexus.android.ui.theme.NexusTheme

/**
 * Single-activity host. Invite links (nexus://i/…) are routed into the contacts
 * tab by the app scaffold.
 */
class MainActivity : ComponentActivity() {

    private val viewModel: NexusViewModel by viewModels()

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotifications()
        handleShareIntent(intent)

        val app = NexusApplication.from(this)

        // The trace of the previous fatal launch (if any) outranks everything.
        val previousCrash = runCatching { CrashReporter.readLast(this) }.getOrNull()
        val startBlocker = previousCrash ?: NexusApplication.containerError

        if (startBlocker != null) {
            setContent {
                NexusTheme {
                    FatalScreen(
                        title = if (previousCrash != null) "سجل الانهيار السابق" else "فشل تشغيل المكوّنات",
                        trace = startBlocker,
                        onDismiss = {
                            if (previousCrash != null) CrashReporter.clearLast(this)
                            recreate()
                        },
                    )
                }
            }
            return
        }

        if (app.connectionManager.participationMode != ParticipationMode.OFFLINE) {
            ConnectionService.start(this)
        }

        runCatching {
            setContent {
                NexusTheme {
                    NexusApp(vm = viewModel)
                }
            }
        }.onFailure { error ->
            Log.e("Nexus", "setContent failed", error)
            setContent {
                NexusTheme {
                    FatalScreen(
                        title = "تعذّر فتح الواجهة",
                        trace = error.stackTraceToString(),
                        onDismiss = { recreate() },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun handleShareIntent(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.data?.let(::uriText)
            else -> null
        }
        if (!text.isNullOrBlank()) {
            // The scaffold picks the invite up from its paste buffer on next open.
            inviteHandoff = text
        }
    }

    private fun uriText(uri: Uri): String? = uri.toString()

    companion object {
        @Volatile
        var inviteHandoff: String? = null
    }
}

/**
 * Last-resort diagnostic screen: guarantees the user sees something readable
 * (a trace, copy and dismiss action) instead of a black window + ANR.
 */
@androidx.compose.runtime.Composable
private fun FatalScreen(title: String, trace: String, onDismiss: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.Top,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.error,
        )
        Text(
            text = "انسخ هذا النص وأرسله لفريق التطوير:",
            modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = trace,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(bottom = 16.dp),
        )
        Button(onClick = onDismiss) { Text("متابعة") }
    }
}
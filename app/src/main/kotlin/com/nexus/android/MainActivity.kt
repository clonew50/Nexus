package com.nexus.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.nexus.android.net.ConnectionService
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
        if (app.connectionManager.participationMode != ParticipationMode.OFFLINE) {
            ConnectionService.start(this)
        }

        setContent {
            NexusTheme {
                NexusApp(vm = viewModel)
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
package dev.shaaban.relay

import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import dev.shaaban.relay.bluetooth.AndroidBleRadio
import dev.shaaban.relay.notifications.NotificationChannels
import dev.shaaban.relay.platform.FileLog
import dev.shaaban.relay.ui.clipboard.ClipboardActivity
import dev.shaaban.relay.ui.main.MainActions
import dev.shaaban.relay.ui.main.MainScreen
import dev.shaaban.relay.ui.main.connectionPermissions
import dev.shaaban.relay.ui.main.isGranted
import dev.shaaban.relay.ui.main.missingAccess
import dev.shaaban.relay.ui.main.notificationsEnabled
import dev.shaaban.relay.ui.otp.OtpActivity
import dev.shaaban.relay.ui.theme.RelayTheme
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {
    private val relay: RelayRuntime by inject()
    private val log: FileLog by inject()
    private val bluetooth: AndroidBleRadio by inject()

    /** Bumped on resume so permissions the user may have changed in Settings are checked again. */
    private var permissionsVersion by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { RelayTheme { Content() } }
    }

    override fun onResume() {
        super.onResume()
        permissionsVersion++
        relay.resumeIfEnabled()
        bluetooth.refresh()
    }

    @Composable
    private fun Content() {
        val enableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            permissionsVersion++
            relay.startService()
        }
        val allowAccessLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            permissionsVersion++
            val blocked = results.any { (permission, allowed) -> !allowed && !shouldShowRequestPermissionRationale(permission) }
            if (blocked) openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            if (relay.running) relay.startService()
        }

        val enable = {
            val missing = connectionPermissions().filterNot { isGranted(it) }
            if (missing.isEmpty()) relay.startService() else enableLauncher.launch(missing.toTypedArray())
        }
        val allowAccess = {
            val missing = connectionPermissions().filterNot { isGranted(it) }
            when {
                missing.isNotEmpty() -> allowAccessLauncher.launch(missing.toTypedArray())
                !notificationsEnabled() -> startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                else -> openSettings(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            }
        }

        MainScreen(
            status = relay.status,
            running = relay.running,
            missingAccess = remember(permissionsVersion) { missingAccess() },
            actions = MainActions(
                enable = { enable() },
                pause = relay::pause,
                reconnect = relay.node::reconnect,
                allowAccess = { allowAccess() },
                pair = { invitation ->
                    if (!relay.running) enable()
                    relay.node.pair(invitation)
                },
                unpair = relay.node::unpair,
                openClipboardSettings = { startActivity(Intent(this, ClipboardActivity::class.java)) },
                openOtpSettings = { startActivity(Intent(this, OtpActivity::class.java)) },
                openServiceNotificationSettings = ::openServiceNotificationSettings,
                shareLogs = ::shareLogs,
            ),
        )
    }

    private fun shareLogs() {
        val uri = FileProvider.getUriForFile(this, "$packageName.logs", log.export())
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        startActivity(Intent.createChooser(send, "Share logs"))
    }

    private fun openSettings(action: String) {
        startActivity(Intent(action, "package:$packageName".toUri()))
    }

    private fun openServiceNotificationSettings() {
        val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, NotificationChannels.SERVICE)
        startActivity(intent)
    }
}

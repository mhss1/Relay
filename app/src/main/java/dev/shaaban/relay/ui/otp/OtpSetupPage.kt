package dev.shaaban.relay.ui.otp

import dev.shaaban.relay.ui.Description
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.shaaban.relay.notifications.RelayNotificationListener
import dev.shaaban.relay.otp.OtpController
import dev.shaaban.relay.ui.SettingsGroup

private const val SENSITIVE_ACCESS_COMMAND = "adb shell cmd appops set --user 0 dev.shaaban.relay RECEIVE_SENSITIVE_NOTIFICATIONS allow"

@Composable
internal fun OtpSetupPage(otp: OtpController, permissionsVersion: Int, copy: (String) -> Unit) {
    val context = LocalContext.current
    val granted = remember(permissionsVersion) { RelayNotificationListener.accessGranted(context) }

    val access = when {
        !granted -> "Grant notification access to Relay OTP. Android offers broad notification access; Relay processes only the apps you select."
        otp.listenerConnected -> "Notification access granted. The listener is connected."
        else -> "Access is granted. Waiting for Android to connect the listener."
    }

    LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SettingsGroup {
                Description(access)
                Button(onClick = { openListenerSettings(context) }, modifier = Modifier.padding(16.dp)) { Text("Open notification access") }
                Description("No SMS permission is needed. If access is blocked after installing the APK, open Relay’s app info and allow restricted settings.")
            }
        }
        item {
            SettingsGroup {
                Description("If Android hides OTP text, grant Relay sensitive-notification access from your Mac using ADB, then turn Relay OTP notification access off and on.")
                Text(SENSITIVE_ACCESS_COMMAND, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { copy(SENSITIVE_ACCESS_COMMAND) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("Copy command")
                }
                Description("This depends on your Android build. Relay cannot grant it to itself. Your notification app must also include the code in its notification text.")
                Description(otp.diagnostic)
            }
        }
    }
}

private fun openListenerSettings(context: Context) {
    val listener = ComponentName(context, RelayNotificationListener::class.java).flattenToString()
    try {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener),
        )
    } catch (_: Exception) {
        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }
}

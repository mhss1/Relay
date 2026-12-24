package dev.shaaban.relay.ui.main

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.shaaban.relay.R
import dev.shaaban.relay.RelayStatus
import dev.shaaban.relay.ui.CardShape
import dev.shaaban.relay.ui.ConnectionCard
import dev.shaaban.relay.ui.IconBadge
import dev.shaaban.relay.ui.RelayTextField
import dev.shaaban.relay.ui.SectionLabel
import dev.shaaban.relay.ui.SettingRow
import dev.shaaban.relay.ui.SettingsGroup
import dev.shaaban.relay.ui.scan.ScanQrCode

class MainActions(
    val enable: () -> Unit,
    val pause: () -> Unit,
    val reconnect: () -> Unit,
    val allowAccess: () -> Unit,
    val pair: (invitation: String) -> Unit,
    val unpair: () -> Unit,
    val openClipboardSettings: () -> Unit,
    val openOtpSettings: () -> Unit,
    val openServiceNotificationSettings: () -> Unit,
    val shareLogs: () -> Unit,
)

@Composable
fun MainScreen(status: RelayStatus, running: Boolean, missingAccess: List<String>, actions: MainActions) {
    Scaffold(containerColor = MaterialTheme.colorScheme.surfaceContainer) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Relay",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 8.dp, bottom = 12.dp),
            )

            ConnectionCard(status, running, onEnable = actions.enable, onPause = actions.pause, onReconnect = actions.reconnect)

            if (status.pairingCode.isNotEmpty()) PairingCodeCard(status, onCancel = actions.unpair)
            if (missingAccess.isNotEmpty()) MissingAccessCard(missingAccess, onAllow = actions.allowAccess)

            SectionLabel("Features")
            SettingsGroup {
                SettingRow(R.drawable.ic_copy, "Clipboard", onClick = actions.openClipboardSettings)
                SettingRow(R.drawable.ic_clipboard, "OTP from notifications", onClick = actions.openOtpSettings)
            }

            if (!status.paired) PairingCard(actions.pair)
            SettingsSection(status.paired, actions)
        }
    }
}

@Composable
private fun PairingCodeCard(status: RelayStatus, onCancel: () -> Unit) {
    Card(
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Confirm on your Mac", style = MaterialTheme.typography.titleLarge)
            Text(status.pairingCode, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
            Text(
                text = "Click Pair on ${status.peerName} only if it shows this code.",
                style = MaterialTheme.typography.bodyMedium,
                color = LocalContentColor.current.copy(alpha = 0.7f),
            )
            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) { Text("Cancel") }
        }
    }
}

@Composable
private fun MissingAccessCard(missing: List<String>, onAllow: () -> Unit) {
    val colors = MaterialTheme.colorScheme

    Card(
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = colors.errorContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(R.drawable.ic_warning, container = colors.error, content = colors.onError)

            Spacer(Modifier.width(16.dp))

            Column(Modifier.weight(1f)) {
                Text("Needs access", style = MaterialTheme.typography.titleMedium)
                Text(missing.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            }

            Button(onClick = onAllow, colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)) {
                Text("Allow")
            }
        }
    }
}

@Composable
private fun PairingCard(pair: (String) -> Unit) {
    val context = LocalContext.current
    var pasting by remember { mutableStateOf(false) }
    var invitation by remember { mutableStateOf("") }

    val scanner = rememberLauncherForActivityResult(ScanQrCode()) { contents -> contents?.let(pair) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed -> if (allowed) scanner.launch(Unit) }

    Card(
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconBadge(
                icon = R.drawable.ic_qr_scanner,
                container = MaterialTheme.colorScheme.secondaryContainer,
                content = MaterialTheme.colorScheme.onSecondaryContainer,
                size = 64.dp,
            )

            Spacer(Modifier.height(16.dp))

            Text("Pair your Mac", style = MaterialTheme.typography.titleLarge)
            Text(
                text = "Relay on Mac → Pair Phone",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(20.dp))

            Button(
                onClick = { if (context.isGranted(Manifest.permission.CAMERA)) scanner.launch(Unit) else camera.launch(Manifest.permission.CAMERA) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Icon(painterResource(R.drawable.ic_qr_scanner), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Scan QR code")
            }

            if (pasting) {
                Spacer(Modifier.height(12.dp))

                RelayTextField(
                    value = invitation,
                    onValueChange = { invitation = it },
                    placeholder = "Invitation code",
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        TextButton(onClick = { pair(invitation.trim()); invitation = "" }, enabled = invitation.isNotBlank()) { Text("Pair") }
                    },
                )
            } else {
                TextButton(onClick = { pasting = true }) { Text("Paste code instead") }
            }
        }
    }
}

@Composable
private fun SettingsSection(paired: Boolean, actions: MainActions) {
    var confirmingRemoval by remember { mutableStateOf(false) }

    SectionLabel("Settings")

    SettingsGroup {
        if (paired) SettingRow(R.drawable.ic_notifications, "Background notification", onClick = actions.openServiceNotificationSettings)
        SettingRow(R.drawable.ic_share, "Share logs", onClick = actions.shareLogs)
        if (paired) {
            SettingRow(
                icon = R.drawable.ic_delete,
                title = "Remove Mac",
                onClick = { confirmingRemoval = true },
                color = MaterialTheme.colorScheme.error,
                trailing = {},
            )
        }
    }

    if (confirmingRemoval) {
        AlertDialog(
            onDismissRequest = { confirmingRemoval = false },
            title = { Text("Remove this Mac?") },
            text = { Text("You'll need to pair again.") },
            confirmButton = {
                TextButton(onClick = { actions.unpair(); confirmingRemoval = false }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingRemoval = false }) { Text("Cancel") }
            },
        )
    }
}

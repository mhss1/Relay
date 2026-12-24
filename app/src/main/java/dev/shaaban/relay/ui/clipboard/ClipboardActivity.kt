package dev.shaaban.relay.ui.clipboard

import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.shaaban.relay.R
import dev.shaaban.relay.RelayRuntime
import dev.shaaban.relay.clipboard.ClipboardTileService
import dev.shaaban.relay.ui.Description
import dev.shaaban.relay.ui.RelayTextField
import dev.shaaban.relay.ui.SectionLabel
import dev.shaaban.relay.ui.SettingRow
import dev.shaaban.relay.ui.SettingsGroup
import dev.shaaban.relay.ui.Toggle
import dev.shaaban.relay.ui.theme.RelayTheme
import org.koin.android.ext.android.inject

class ClipboardActivity : ComponentActivity() {
    private val relay: RelayRuntime by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { RelayTheme { ClipboardScreen() } }
    }

    @Composable
    private fun ClipboardScreen() {
        Scaffold(containerColor = MaterialTheme.colorScheme.surfaceContainer) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::finish) {
                        Icon(painterResource(R.drawable.ic_chevron), "Back", Modifier.rotate(180f))
                    }
                    Text("Clipboard", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                }

                LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        SettingsGroup {
                            Description("Text copied on your Mac is copied to the phone automatically. To send text to the Mac, share it to Relay, or use the Quick Settings tile to send the phone's clipboard.")
                            SettingRow(R.drawable.ic_add, "Add clipboard tile", onClick = ::addClipboardTile)
                        }
                    }

                    item { SectionLabel("Links copied on your Mac") }
                    item {
                        SettingsGroup {
                            Toggle("Continue browsing", "Get a notification to open the link on your phone", relay.continueBrowsing) { relay.continueBrowsing = it }
                            Toggle("Continue watching", "Get a notification to open YouTube links in the YouTube app", relay.continueWatching) { relay.continueWatching = it }
                        }
                    }

                    if (relay.continueBrowsing) {
                        item { SectionLabel("Excluded sites") }
                        item { ExcludedSites(relay.excludedDomains, onExclude = relay::excludeDomain, onInclude = relay::includeDomain) }
                    }

                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }

    private fun addClipboardTile() {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, ClipboardTileService::class.java),
            getString(R.string.clipboard_tile_label),
            Icon.createWithResource(this, R.drawable.ic_relay),
            mainExecutor,
        ) {}
    }
}

@Composable
private fun ExcludedSites(domains: List<String>, onExclude: (String) -> Unit, onInclude: (String) -> Unit) {
    var domain by remember { mutableStateOf("") }
    val add = {
        onExclude(domain)
        domain = ""
    }

    SettingsGroup {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (domains.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    domains.forEach { excluded ->
                        InputChip(
                            selected = false,
                            onClick = { onInclude(excluded) },
                            label = { Text(excluded) },
                            trailingIcon = {
                                Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove", modifier = Modifier.size(InputChipDefaults.IconSize))
                            },
                        )
                    }
                }
            }

            RelayTextField(
                value = domain,
                onValueChange = { domain = it },
                placeholder = "Add a domain",
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (domain.isNotBlank()) add() }),
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = {
                    IconButton(onClick = add, enabled = domain.isNotBlank()) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = "Exclude")
                    }
                },
            )
        }
    }
}

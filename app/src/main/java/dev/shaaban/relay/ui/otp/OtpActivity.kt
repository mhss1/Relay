package dev.shaaban.relay.ui.otp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.shaaban.relay.R
import dev.shaaban.relay.RelayRuntime
import dev.shaaban.relay.otp.OtpController
import dev.shaaban.relay.platform.PhoneClipboard
import dev.shaaban.relay.ui.theme.RelayTheme
import org.koin.android.ext.android.inject

enum class OtpPage(val title: String) {
    SETTINGS("One-time codes"),
    SETUP("Notification access"),
    APPS("Selected apps"),
    SENSITIVE_PHRASES("Sensitive phrases"),
    IGNORED_PHRASES("Ignored phrases"),
    CLEANUP_PHRASES("Cleanup phrases"),
    TEST("Detection test"),
}

class OtpActivity : ComponentActivity() {
    private val otp: OtpController by inject()
    private val relay: RelayRuntime by inject()
    private val clipboard: PhoneClipboard by inject()

    /** Bumped on resume so pages re-check permissions the user may have changed in Settings. */
    private var permissionsVersion by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { RelayTheme { OtpScreen() } }
    }

    override fun onResume() {
        super.onResume()
        permissionsVersion++
    }

    @Composable
    private fun OtpScreen() {
        var page by rememberSaveable { mutableStateOf(OtpPage.SETTINGS) }
        val back = { if (page == OtpPage.SETTINGS) finish() else page = OtpPage.SETTINGS }
        BackHandler(page != OtpPage.SETTINGS) { page = OtpPage.SETTINGS }

        Scaffold(containerColor = MaterialTheme.colorScheme.surfaceContainer) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = back) {
                        Icon(painterResource(R.drawable.ic_chevron), "Back", Modifier.rotate(180f))
                    }
                    Text(page.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                }

                when (page) {
                    OtpPage.SETTINGS -> OtpSettingsPage(otp, relayActive = relay.enabled && relay.running, permissionsVersion) { page = it }
                    OtpPage.SETUP -> OtpSetupPage(otp, permissionsVersion) { clipboard.write(it, "Relay setup") }
                    OtpPage.APPS -> OtpAppsPage(otp)
                    OtpPage.SENSITIVE_PHRASES -> OtpPhrasesPage(otp, PhraseList.SENSITIVE)
                    OtpPage.IGNORED_PHRASES -> OtpPhrasesPage(otp, PhraseList.IGNORED)
                    OtpPage.CLEANUP_PHRASES -> OtpPhrasesPage(otp, PhraseList.CLEANUP)
                    OtpPage.TEST -> OtpTestPage(otp)
                }
            }
        }
    }
}

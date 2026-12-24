package dev.shaaban.relay.ui.otp

import dev.shaaban.relay.ui.Description
import dev.shaaban.relay.ui.Toggle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.shaaban.relay.R
import dev.shaaban.relay.notifications.RelayNotificationListener
import dev.shaaban.relay.otp.OtpController
import dev.shaaban.relay.otp.OtpRules
import dev.shaaban.relay.otp.OtpSettings
import dev.shaaban.relay.ui.SectionLabel
import dev.shaaban.relay.ui.SettingRow
import dev.shaaban.relay.ui.SettingsGroup

@Composable
internal fun OtpSettingsPage(otp: OtpController, relayActive: Boolean, permissionsVersion: Int, navigate: (OtpPage) -> Unit) {
    val context = LocalContext.current
    val settings = otp.settings
    val rules = settings.rules
    val access = remember(permissionsVersion) { RelayNotificationListener.accessGranted(context) }
    val save = otp::save

    val status = when {
        !settings.enabled -> "Detection is paused"
        !access -> "Grant Relay OTP notification access to start listening"
        else -> otp.diagnostic
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("otp-settings"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SettingsGroup {
                Toggle("Detect OTPs", "Automatically process new notifications from your selected apps", settings.enabled) {
                    save(settings.copy(enabled = it))
                    if (it && !RelayNotificationListener.accessGranted(context)) navigate(OtpPage.SETUP)
                }
                Description(status)
                if (otp.lastResult.isNotBlank()) Description(otp.lastResult)
            }
        }

        item {
            SettingsGroup {
                SettingRow(R.drawable.ic_notifications, "Notification access", { navigate(OtpPage.SETUP) })
                SettingRow(R.drawable.ic_add, "Selected apps (${settings.packages.size})", { navigate(OtpPage.APPS) })
            }
        }

        item { SectionLabel("Automatic copying") }
        item {
            SettingsGroup {
                Toggle("Copy to phone", "Copy only the detected code", settings.copyToPhone) { save(settings.copy(copyToPhone = it)) }
                Toggle("Send to Mac", "Copy automatically over Relay’s encrypted connection", settings.sendToMac) { save(settings.copy(sendToMac = it)) }
                Description(
                    if (relayActive) "Only the newest code waits for the Mac. Delivery expires after the window below."
                    else "Enable Relay’s connection on the main screen for automatic Mac delivery.",
                )
                NumberSetting("Mac delivery window (seconds)", settings.deliverySeconds, OtpSettings.DELIVERY_SECONDS) {
                    save(settings.copy(deliverySeconds = it))
                }
            }
        }

        item { SectionLabel("Detection") }
        item {
            SettingsGroup {
                SettingRow(R.drawable.ic_add, "Sensitive phrases", { navigate(OtpPage.SENSITIVE_PHRASES) })
                SettingRow(R.drawable.ic_close, "Ignored phrases", { navigate(OtpPage.IGNORED_PHRASES) })
                SettingRow(R.drawable.ic_refresh, "Cleanup phrases", { navigate(OtpPage.CLEANUP_PHRASES) })
                SettingRow(R.drawable.ic_clipboard, "Test detection", { navigate(OtpPage.TEST) })
                NumberSetting("Minimum code length", rules.minLength, OtpRules.CODE_LENGTH.first..rules.maxLength) {
                    save(settings.copy(rules = rules.copy(minLength = it)))
                }
                NumberSetting("Maximum code length", rules.maxLength, rules.minLength..OtpRules.CODE_LENGTH.last) {
                    save(settings.copy(rules = rules.copy(maxLength = it)))
                }
                Toggle("Alphanumeric codes", "Allow codes such as A1B2C3", rules.alphanumeric) {
                    save(settings.copy(rules = rules.copy(alphanumeric = it)))
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

package dev.shaaban.relay.ui.otp

import dev.shaaban.relay.ui.RelayTextField
import dev.shaaban.relay.ui.Description
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.shaaban.relay.otp.OtpController
import dev.shaaban.relay.otp.OtpDetection
import dev.shaaban.relay.otp.OtpDetector
import dev.shaaban.relay.otp.OtpLimits
import dev.shaaban.relay.ui.SettingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val SAMPLE_TEXT = "Your verification code is 012345. Do not share it."
private const val TYPING_DEBOUNCE_MILLIS = 150L

/** Runs the detector on typed text, and posts a real test notification through the listener. */
@Composable
internal fun OtpTestPage(otp: OtpController) {
    val context = LocalContext.current
    var input by rememberSaveable { mutableStateOf(SAMPLE_TEXT) }
    var result by remember { mutableStateOf<OtpDetection?>(null) }
    val rules = otp.settings.rules
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) otp.postTestNotification()
    }

    LaunchedEffect(input, rules) {
        delay(TYPING_DEBOUNCE_MILLIS)
        result = withContext(Dispatchers.Default) { OtpDetector(rules).detect(input) }
    }

    LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            RelayTextField(
                value = input,
                onValueChange = { input = it.take(OtpLimits.MAX_MESSAGE_LENGTH) },
                label = "Sample notification text",
                minLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            SettingsGroup {
                val detection = result
                Description(detection?.explanation ?: "Checking…")
                if (detection != null) {
                    Text(highlighted(detection, MaterialTheme.colorScheme.primaryContainer), Modifier.padding(16.dp))
                    Description(detection.code?.let { "Would copy: $it" } ?: "Would not copy automatically")
                }
            }
        }
        item {
            Text(
                "Typing here never copies or sends a code. Post a test notification below to exercise the notification listener and your automatic-copy settings.",
                Modifier.padding(8.dp),
            )
        }
        item {
            Button(
                onClick = {
                    val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                    if (granted) otp.postTestNotification() else notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                },
                enabled = otp.settings.enabled && otp.listenerConnected,
            ) { Text("Post test notification") }
        }
        item {
            Text(
                "Enable detection and grant notification access first. Test notifications are allowed explicitly; other Relay notifications are ignored.",
                Modifier.padding(8.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** The detected text with every candidate code highlighted. */
private fun highlighted(detection: OtpDetection, highlight: Color): AnnotatedString = buildAnnotatedString {
    var offset = 0
    detection.candidates.sortedBy { it.start }.forEach { candidate ->
        if (candidate.start < offset) return@forEach
        append(detection.text.substring(offset, candidate.start))
        withStyle(SpanStyle(background = highlight, fontWeight = FontWeight.Bold)) {
            append(detection.text.substring(candidate.start, candidate.end))
        }
        offset = candidate.end
    }
    append(detection.text.substring(offset))
}

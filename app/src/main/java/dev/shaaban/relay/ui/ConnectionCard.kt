package dev.shaaban.relay.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.shaaban.relay.Connection
import dev.shaaban.relay.R
import dev.shaaban.relay.RelayStatus

/**
 * The phone and the Mac. Particles flow between them while connected; otherwise the reason is written in their place.
 * The transport's icon sits inside the phone. Tapping the card pauses or resumes Relay.
 */
@Composable
fun ConnectionCard(status: RelayStatus, running: Boolean, onEnable: () -> Unit, onPause: () -> Unit, onReconnect: () -> Unit) {
    val connection = if (running) status.connection else Connection.OFFLINE
    val connected = connection == Connection.LAN || connection == Connection.BLUETOOTH
    val colors = MaterialTheme.colorScheme
    // Light: white, turning grey when connected. Dark: grey, turning as dark as the other cards when connected.
    val highlighted = connected != isSystemInDarkTheme()

    Card(
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = if (highlighted) colors.primaryContainer else colors.surfaceContainerLowest),
        modifier = Modifier.fillMaxWidth(),
    ) {
        val muted = LocalContentColor.current.copy(alpha = 0.7f)

        Column(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = status.paired, onClickLabel = if (running) "Pause" else "Resume") { if (running) onPause() else onEnable() }
                .padding(18.dp),
        ) {
            ConnectionFlow(
                flowing = connected,
                phoneIcon = transportIcon(connection),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { if (connected) contentDescription = "Connected" },
            ) {
                val problem = if (connected) null else Problem(problem(status, running), retry = running && status.paired)

                Crossfade(problem, label = "problem") { shown ->
                    if (shown != null) ProblemLabel(shown, onReconnect)
                }
            }

            details(status, connected).forEach { line ->
                Text(line, style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.padding(top = 12.dp))
            }
        }
    }
}

/** Why no particles are flowing, and whether tapping it should try to connect again. */
private data class Problem(val text: String, val retry: Boolean)

@Composable
private fun ProblemLabel(problem: Problem, onReconnect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(enabled = problem.retry, onClickLabel = "Reconnect", onClick = onReconnect)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(problem.text, style = MaterialTheme.typography.labelLarge, maxLines = 1)

        if (problem.retry) {
            Spacer(Modifier.width(6.dp))
            Icon(painterResource(R.drawable.ic_refresh), contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

private fun transportIcon(connection: Connection) = when (connection) {
    Connection.LAN -> R.drawable.ic_wifi
    Connection.BLUETOOTH -> R.drawable.ic_bluetooth
    else -> null
}

private fun problem(status: RelayStatus, running: Boolean): String {
    if (!running) return if (status.paired) "Paused" else "Not paired"

    return when (status.connection) {
        Connection.CONNECTING -> "Connecting…"
        Connection.PAIRING -> "Pairing…"
        Connection.UNPAIRED -> "Not paired"
        else -> "Not connected"
    }
}

private fun details(status: RelayStatus, connected: Boolean) = buildList {
    if (status.updateHint.isNotEmpty()) add(status.updateHint)
    if (status.pendingLinks > 0) add("${status.pendingLinks} queued")
    if (!connected && status.message.isNotBlank()) add(status.message)
}

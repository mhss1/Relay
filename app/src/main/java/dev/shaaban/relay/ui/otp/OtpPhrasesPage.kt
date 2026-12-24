package dev.shaaban.relay.ui.otp

import dev.shaaban.relay.ui.RelayTextField
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.shaaban.relay.R
import dev.shaaban.relay.otp.OtpController
import dev.shaaban.relay.otp.OtpDetector
import dev.shaaban.relay.otp.OtpPhrase
import dev.shaaban.relay.otp.OtpRules
import dev.shaaban.relay.ui.SettingsGroup

/** The three editable phrase lists of [OtpRules]. */
internal enum class PhraseList(val description: String, val emptyHint: String) {
    SENSITIVE("Look for a code near one of these phrases. Phrases match whole words, including Arabic.", "Detection needs at least one sensitive phrase."),
    IGNORED("Messages matching any of these phrases are skipped.", "Add one or restore defaults."),
    CLEANUP("Remove matching text before looking for a code.", "Add one or restore defaults.");

    fun of(rules: OtpRules): List<OtpPhrase> = when (this) {
        SENSITIVE -> rules.sensitive
        IGNORED -> rules.ignored
        CLEANUP -> rules.cleanup
    }

    fun replace(rules: OtpRules, phrases: List<OtpPhrase>): OtpRules = when (this) {
        SENSITIVE -> rules.copy(sensitive = phrases)
        IGNORED -> rules.copy(ignored = phrases)
        CLEANUP -> rules.copy(cleanup = phrases)
    }
}

@Composable
internal fun OtpPhrasesPage(otp: OtpController, kind: PhraseList) {
    val phrases = kind.of(otp.settings.rules)
    var editing by remember { mutableStateOf<Int?>(null) } // -1 adds a new phrase.
    var confirmingReset by remember { mutableStateOf(false) }
    val save = { updated: List<OtpPhrase> -> otp.save(otp.settings.copy(rules = kind.replace(otp.settings.rules, updated))) }

    LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text(kind.description, Modifier.padding(8.dp)) }
        item {
            Row {
                Button(onClick = { editing = -1 }, enabled = phrases.size < OtpRules.MAX_PHRASES) { Text("Add phrase") }
                TextButton(onClick = { confirmingReset = true }) { Text("Reset defaults") }
            }
        }
        items(phrases.indices.toList(), key = { it }) { index ->
            PhraseRow(phrases[index], onEdit = { editing = index }, onDelete = { save(phrases.filterIndexed { i, _ -> i != index }) })
        }
        if (phrases.isEmpty()) item { Text("No phrases. ${kind.emptyHint}", Modifier.padding(8.dp)) }
    }

    editing?.let { index ->
        PhraseDialog(phrases.getOrNull(index), onDismiss = { editing = null }) { phrase ->
            save(if (index < 0) phrases + phrase else phrases.toMutableList().also { it[index] = phrase })
            editing = null
        }
    }

    if (confirmingReset) {
        AlertDialog(
            onDismissRequest = { confirmingReset = false },
            title = { Text("Restore default phrases?") },
            text = { Text("Your custom phrases in this list will be replaced.") },
            confirmButton = {
                TextButton(onClick = { save(kind.of(OtpRules())); confirmingReset = false }) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { confirmingReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PhraseRow(phrase: OtpPhrase, onEdit: () -> Unit, onDelete: () -> Unit) {
    SettingsGroup {
        Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClick = onEdit).padding(vertical = 12.dp)) {
                Text(phrase.text)
                Text(if (phrase.regex) "Regex" else "Plain text", style = MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick = onEdit) { Text("Edit") }
            IconButton(onClick = onDelete) { Icon(painterResource(R.drawable.ic_close), "Delete phrase") }
        }
    }
}

@Composable
private fun PhraseDialog(existing: OtpPhrase?, onDismiss: () -> Unit, onSave: (OtpPhrase) -> Unit) {
    var text by remember(existing) { mutableStateOf(existing?.text.orEmpty()) }
    var regex by remember(existing) { mutableStateOf(existing?.regex ?: false) }
    val phrase = OtpPhrase(text.trim(), regex)
    val error = OtpDetector.validate(phrase)
    val showError = text.isNotEmpty() && error != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add phrase" else "Edit phrase") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RelayTextField(text, { text = it.take(OtpRules.MAX_PHRASE_LENGTH) }, label = "Phrase", isError = showError)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(regex, { regex = it })
                    Text("Advanced regex")
                }
                if (regex) {
                    Text(
                        "Supports classes, alternatives and one ? or bounded {n,m} repetition (up to 64). Groups, * and + are unsupported.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (showError) Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(phrase) }, enabled = error == null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

package dev.shaaban.relay.ui.otp

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.shaaban.relay.ui.RelayTextField

/** A number field with its own Save button, enabled only for a changed value within [range]. */
@Composable
internal fun NumberSetting(label: String, value: Int, range: IntRange, onSave: (Int) -> Unit) {
    var input by remember(value) { mutableStateOf(value.toString()) }
    val parsed = input.toIntOrNull()
    val valid = parsed != null && parsed in range

    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RelayTextField(
            value = input,
            onValueChange = { input = it.filter(Char::isDigit).take(4) },
            label = label,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = !valid,
            supportingText = if (valid) "" else "${range.first}–${range.last}",
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(4.dp))
        TextButton(onClick = { if (valid) onSave(parsed) }, enabled = valid && parsed != value) { Text("Save") }
    }
}

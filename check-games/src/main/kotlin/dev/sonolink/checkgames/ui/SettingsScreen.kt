package dev.sonolink.checkgames.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Switch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.sonolink.check.rules.Variants
import dev.sonolink.checkgames.settings.Settings
import dev.sonolink.checkgames.settings.VariantSwitch
import dev.sonolink.core.phy.Profile

/** Name, sound profile and house rules; saved with the Save button. */
@Composable
fun SettingsScreen(settings: Settings, onSave: (Settings) -> Unit, modifier: Modifier = Modifier) {
    var name by remember(settings) { mutableStateOf(settings.name) }
    var profile by remember(settings) { mutableStateOf(settings.profile) }
    var variants by remember(settings) { mutableStateOf(settings.variants) }
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(Settings.MAX_NAME_LENGTH) },
            label = { Text("Your name at the table") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(24.dp))
        Text("Sound", style = MaterialTheme.typography.titleMedium)
        ProfileOption(
            "Ultrasonic (recommended)", "Near 18 kHz, inaudible to most people.",
            selected = profile == Profile.ULTRASONIC_ROBUST,
        ) { profile = Profile.ULTRASONIC_ROBUST }
        ProfileOption(
            "Audible", "Around 5 kHz, you will hear it. For phones that cannot play ultrasound.",
            selected = profile == Profile.AUDIBLE_ROBUST,
        ) { profile = Profile.AUDIBLE_ROBUST }
        Text(
            "Every phone at the table must use the same sound setting.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.height(24.dp))
        Text("House rules", style = MaterialTheme.typography.titleMedium)
        Text(
            "Used in practice and when you host. Guests play with the host's rules.",
            style = MaterialTheme.typography.bodySmall,
        )
        HandSizeRow(variants.handSize) { variants = variants.copy(handSize = it) }
        for (switch in VariantSwitch.entries) {
            VariantRow(switch.title, switch.detail, switch.get(variants)) { variants = switch.set(variants, it) }
        }
        Spacer(Modifier.height(32.dp))
        Button(
            onClick = { onSave(Settings(name, profile, variants)) },
            modifier = Modifier.fillMaxWidth(0.7f).align(Alignment.CenterHorizontally),
        ) { Text("Save") }
    }
}

@Composable
private fun ProfileOption(title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().selectable(selected = selected, onClick = onClick).padding(vertical = 8.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(Modifier.padding(start = 8.dp)) {
            Text(title)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun HandSizeRow(handSize: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text("Cards dealt", modifier = Modifier.weight(1f))
        FilledTonalButton(
            onClick = { onChange(handSize - 1) },
            enabled = handSize > Variants.MIN_HAND,
            modifier = Modifier.semantics { contentDescription = "Fewer cards" },
        ) { Text("-") }
        Text("$handSize", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 12.dp))
        FilledTonalButton(
            onClick = { onChange(handSize + 1) },
            enabled = handSize < Variants.MAX_HAND,
            modifier = Modifier.semantics { contentDescription = "More cards" },
        ) { Text("+") }
    }
}

@Composable
private fun VariantRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

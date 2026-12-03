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
import androidx.compose.material3.Button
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
import dev.sonolink.checkgames.settings.Settings
import dev.sonolink.core.phy.Profile

/** Name and sound profile; saved when leaving the screen. */
@Composable
fun SettingsScreen(settings: Settings, onSave: (String, Profile) -> Unit, modifier: Modifier = Modifier) {
    var name by remember(settings) { mutableStateOf(settings.name) }
    var profile by remember(settings) { mutableStateOf(settings.profile) }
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
        Spacer(Modifier.height(32.dp))
        Button(
            onClick = { onSave(name, profile) },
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

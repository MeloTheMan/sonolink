package dev.sonolink.sonoclip.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.sonolink.core.phy.Profile
import dev.sonolink.sonoclip.settings.ClipSettings

/** Name, group code, "Replace my clipboard", "Share every copy" and sound profile; saved with Save. */
@Composable
fun SettingsScreen(
    settings: ClipSettings,
    onSave: (draft: ClipSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    var name by remember(settings) { mutableStateOf(settings.name) }
    var replace by remember(settings) { mutableStateOf(settings.replaceClipboard) }
    var profile by remember(settings) { mutableStateOf(settings.profile) }
    var code by remember(settings) { mutableStateOf(settings.groupCode) }
    var auto by remember(settings) { mutableStateOf(settings.shareEveryCopy) }
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(ClipSettings.MAX_NAME_LENGTH) },
            label = { Text("Name of this phone") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.take(ClipSettings.MAX_CODE_LENGTH) },
            label = { Text("Group code (optional)") },
            supportingText = {
                Text("Phones with the same code form a private, encrypted group. Leave empty for an open group.")
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().toggleable(value = replace, onValueChange = { replace = it }),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Replace my clipboard")
                Text("Received texts are ready to paste.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = replace, onCheckedChange = null)
        }
        Spacer(Modifier.height(16.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().toggleable(value = auto, onValueChange = { auto = it }),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Share every copy")
                Text(
                    "While SonoClip is open, each new text you copy is sent to the group without asking. " +
                        "Sensitive texts and texts that take a minute or more are not.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = auto, onCheckedChange = null)
        }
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
            "Every phone of the group must use the same sound setting and code. Changing the name, the code or " +
                "the sound leaves the group and forms a new one.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.height(32.dp))
        Button(
            onClick = {
                onSave(
                    settings.copy(
                        name = name, replaceClipboard = replace, profile = profile, groupCode = code,
                        shareEveryCopy = auto,
                    ),
                )
            },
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

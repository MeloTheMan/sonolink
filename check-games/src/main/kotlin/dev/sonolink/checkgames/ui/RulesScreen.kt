package dev.sonolink.checkgames.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.sonolink.checkgames.settings.RulesText
import dev.sonolink.checkgames.ui.components.PlayingCard

/** How to play: the default rules of design §3.3, illustrated with cards, and the fairness note. */
@Composable
fun RulesScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Text("How to play", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        for (section in RulesText.sections) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(section.title, style = MaterialTheme.typography.titleMedium)
                    Text(section.body, style = MaterialTheme.typography.bodyMedium)
                }
                if (section.example.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        section.example.forEach { PlayingCard(it, width = 40.dp) }
                    }
                }
            }
        }
        FilledTonalButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth(0.7f).padding(top = 24.dp).align(Alignment.CenterHorizontally),
        ) { Text("Back") }
    }
}

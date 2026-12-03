package dev.sonolink.checkgames.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.checkgames.practice.PracticeController
import dev.sonolink.checkgames.ui.components.PlayingCard

/** Entry points of the Home screen. */
data class HomeActions(
    val onPractice: () -> Unit,
    val onHost: () -> Unit,
    val onJoin: () -> Unit,
    val onRules: () -> Unit,
    val onSettings: () -> Unit,
    val onRetryPermission: () -> Unit,
)

/** Home screen: the entry points of the app; [permissionText] explains a refused microphone permission. */
@Composable
fun HomeScreen(actions: HomeActions, playerName: String, permissionText: String?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlayingCard(Card.of(7, Suit.HEARTS))
            PlayingCard(Card.JOKER_1)
            PlayingCard(Card.of(Card.JACK, Suit.SPADES))
        }
        Spacer(Modifier.height(24.dp))
        Text("Check Games", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
        Text(
            "The Cameroonian card game, played by sound.",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            "Playing as $playerName",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(32.dp))
        Button(onClick = actions.onPractice, modifier = Modifier.widthIn(min = 240.dp)) {
            Text("Practice against bots")
        }
        Button(onClick = actions.onHost, modifier = Modifier.widthIn(min = 240.dp).padding(top = 8.dp)) {
            Text("Host a game")
        }
        Button(onClick = actions.onJoin, modifier = Modifier.widthIn(min = 240.dp).padding(top = 8.dp)) {
            Text("Join a game")
        }
        FilledTonalButton(
            onClick = actions.onRules,
            modifier = Modifier.widthIn(min = 240.dp).padding(top = 8.dp),
        ) {
            Text("How to play")
        }
        FilledTonalButton(
            onClick = actions.onSettings,
            modifier = Modifier.widthIn(min = 240.dp).padding(top = 8.dp),
        ) {
            Text("Settings")
        }
        permissionText?.let {
            Spacer(Modifier.height(24.dp))
            PermissionCard(it, actions.onRetryPermission)
        }
    }
}

/** Practice setup: choose 1 to 5 bots. */
@Composable
fun PracticeSetupScreen(
    botCount: Int,
    onBotCount: (Int) -> Unit,
    onStart: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Practice", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Text("How many bots at the table?", modifier = Modifier.padding(top = 12.dp, bottom = 16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in 1..PracticeController.MAX_BOTS) {
                if (n == botCount) {
                    Button(onClick = { onBotCount(n) }) { Text("$n") }
                } else {
                    FilledTonalButton(onClick = { onBotCount(n) }) { Text("$n") }
                }
            }
        }
        Text(
            PracticeController.BOT_NAMES.take(botCount).joinToString(", "),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 12.dp),
        )
        Spacer(Modifier.height(32.dp))
        Button(onClick = onStart, modifier = Modifier.fillMaxWidth(0.7f)) { Text("Deal") }
        FilledTonalButton(onClick = onBack, modifier = Modifier.fillMaxWidth(0.7f).padding(top = 8.dp)) {
            Text("Back")
        }
    }
}

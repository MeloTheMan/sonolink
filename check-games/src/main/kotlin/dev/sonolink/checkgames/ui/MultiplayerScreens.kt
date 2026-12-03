package dev.sonolink.checkgames.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.sonolink.checkgames.multiplayer.GameItemView
import dev.sonolink.checkgames.multiplayer.LobbyView
import dev.sonolink.checkgames.ui.theme.Pumpkin
import dev.sonolink.core.util.SessionId

/** Waiting room: players at the table and, for the host, the Start button. */
@Composable
fun LobbyScreen(
    view: LobbyView?,
    volumeHint: String?,
    onStart: () -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (view == null) {
            Spacer(Modifier.height(48.dp))
            CircularProgressIndicator()
            Text("Opening the table\u2026", modifier = Modifier.padding(top = 16.dp))
        } else {
            Text(view.title, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
            Text(view.countText, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(16.dp))
            for (name in view.players) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) {
                    Text(name, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(view.status, style = MaterialTheme.typography.bodyMedium)
            Text(view.rulesText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            if (!view.isHost) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
        }
        volumeHint?.let { VolumeHint(it) }
        Spacer(Modifier.weight(1f))
        if (view?.isHost == true) {
            Button(onClick = onStart, enabled = view.startEnabled, modifier = Modifier.fillMaxWidth(0.7f)) {
                Text("Start the game")
            }
        }
        FilledTonalButton(onClick = onLeave, modifier = Modifier.fillMaxWidth(0.7f).padding(top = 8.dp)) {
            Text("Leave")
        }
    }
}

/** Nearby tables, with join progress and the last failure. */
@Composable
fun JoinListScreen(
    view: JoinListView,
    volumeHint: String?,
    onJoin: (SessionId) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Join a game", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                "Listening for tables nearby. A table is heard within about 10 s.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        volumeHint?.let { VolumeHint(it) }
        view.error?.let {
            Text(it, color = Pumpkin, modifier = Modifier.padding(top = 12.dp))
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp)) {
            items(view.games, key = { it.id.value }) { game ->
                GameRow(game, joining = view.joining == game.id, busy = view.joining != null, onJoin = onJoin)
            }
        }
        FilledTonalButton(onClick = onBack, modifier = Modifier.fillMaxWidth(0.7f)) { Text("Back") }
    }
}

@Composable
private fun GameRow(game: GameItemView, joining: Boolean, busy: Boolean, onJoin: (SessionId) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(game.title, fontWeight = FontWeight.Bold)
                Text(game.playersText, style = MaterialTheme.typography.bodySmall)
                if (joining) Text("Joining by sound, up to 16 s\u2026", style = MaterialTheme.typography.bodySmall)
            }
            if (joining) {
                CircularProgressIndicator(Modifier.size(24.dp))
            } else {
                Button(onClick = { onJoin(game.id) }, enabled = game.joinable && !busy) { Text("Join") }
            }
        }
    }
}

@Composable
private fun VolumeHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.padding(top = 12.dp),
    )
}

/** Asks before leaving a multiplayer game. */
@Composable
fun LeaveDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Leave the game?") },
        text = { Text("The other players continue without you; your cards go under the draw pile.") },
        confirmButton = { Button(onClick = onConfirm) { Text("Leave") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Stay") } },
    )
}

/** Shown on Home after the microphone permission was refused. */
@Composable
fun PermissionCard(text: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Microphone needed", fontWeight = FontWeight.Bold, color = Pumpkin)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Text(
                "If no prompt appears, allow the microphone in the system settings of Check Games.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onRetry) { Text("Allow microphone") }
        }
    }
}

package dev.sonolink.checkgames.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.checkgames.ui.components.CardBack
import dev.sonolink.checkgames.ui.components.PlayingCard
import dev.sonolink.checkgames.ui.components.suitColor
import dev.sonolink.checkgames.ui.theme.Pumpkin

/** Actions of the table screen. */
data class TableActions(
    val onCard: (Card) -> Unit,
    val onCheck: (Boolean) -> Unit,
    val onPlay: (Suit?) -> Unit,
    val onDraw: () -> Unit,
    val onPlayAgain: (() -> Unit)?,
    val onHome: () -> Unit,
)

/** The game table: opponents, piles, status line, hand and actions. */
@Composable
fun TableScreen(view: TableView, actions: TableActions, modifier: Modifier = Modifier) {
    var pickingSuit by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().padding(12.dp)) {
        Opponents(view.opponents)
        Spacer(Modifier.height(12.dp))
        Piles(view, Modifier.fillMaxWidth().weight(1f))
        StatusLines(view)
        Spacer(Modifier.height(8.dp))
        Hand(view, actions.onCard)
        Spacer(Modifier.height(8.dp))
        ActionsRow(view, actions, onJackPlay = { pickingSuit = true })
    }
    if (pickingSuit) {
        SuitPicker(
            onPick = { suit ->
                pickingSuit = false
                actions.onPlay(suit)
            },
            onDismiss = { pickingSuit = false },
        )
    }
    view.winnerName?.let { winner ->
        WinnerDialog(winner, view.iWon, actions.onPlayAgain, actions.onHome)
    }
}

@Composable
private fun Opponents(opponents: List<OpponentView>) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        for (o in opponents) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (o.isTurn) Pumpkin else MaterialTheme.colorScheme.surface,
                contentColor = if (o.isTurn) Color.Black else MaterialTheme.colorScheme.onSurface,
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text(o.name, fontWeight = FontWeight.Bold)
                    val count = if (o.out) "out" else if (o.cardCount == 1) "1 card" else "${o.cardCount} cards"
                    Text(count, style = MaterialTheme.typography.bodySmall)
                    if (o.checkCalled) {
                        Text("CHECK!", color = if (o.isTurn) Color.Black else Pumpkin, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun Piles(view: TableView, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CardBack(view.drawPileSize, width = 72.dp)
                Text("Draw pile", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PlayingCard(view.topCard, width = 84.dp)
                Text("Top card", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val suit = view.activeSuit
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (view.commandActive) Pumpkin else Color.White,
                ) {
                    Text(
                        text = suit?.symbol ?: "Any",
                        color = if (view.commandActive) Color.Black else suitColor(suit),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                    )
                }
                Text(
                    if (view.commandActive) "Commanded" else "Suit",
                    style = MaterialTheme.typography.labelSmall,
                )
                if (view.pendingPenalty > 0) {
                    Text(
                        "+${view.pendingPenalty}",
                        color = Pumpkin,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLines(view: TableView) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        view.lastMoveText?.let { Text(it, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center) }
        Text(
            view.turnText,
            style = MaterialTheme.typography.titleMedium,
            color = if (view.isMyTurn) Pumpkin else MaterialTheme.colorScheme.onBackground,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        view.linkText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        val hint = view.selectionError ?: if (view.myCheckCalled) "You announced CHECK" else null
        hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
    }
}

@Composable
private fun Hand(view: TableView, onCard: (Card) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .horizontalScroll(rememberScrollState())
            .padding(start = 8.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
    ) {
        for (c in view.hand) {
            PlayingCard(c.card, badge = c.selectionIndex, onClick = { onCard(c.card) })
        }
    }
}

@Composable
private fun ActionsRow(view: TableView, actions: TableActions, onJackPlay: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Button(
            onClick = { if (view.needsSuitChoice) onJackPlay() else actions.onPlay(null) },
            enabled = view.playEnabled,
            modifier = Modifier.weight(1f),
        ) { Text(view.playLabel) }
        FilledTonalButton(onClick = actions.onDraw, enabled = view.drawEnabled, modifier = Modifier.weight(1f)) {
            Text(view.drawLabel)
        }
        if (view.showCheckToggle) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .toggleable(value = view.checkOn, role = Role.Switch, onValueChange = actions.onCheck)
                    .semantics { contentDescription = "Announce CHECK" },
            ) {
                Switch(checked = view.checkOn, onCheckedChange = null)
                Text("CHECK", style = MaterialTheme.typography.labelSmall, color = Pumpkin)
            }
        }
    }
}

@Composable
private fun SuitPicker(onPick: (Suit) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Command a suit") },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (suit in Suit.entries) {
                    Surface(shape = RoundedCornerShape(12.dp), color = Color.White, onClick = { onPick(suit) }) {
                        Text(
                            suit.symbol,
                            color = suitColor(suit),
                            style = MaterialTheme.typography.headlineLarge,
                            modifier = Modifier.width(48.dp).padding(vertical = 8.dp),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun WinnerDialog(winner: String, iWon: Boolean, onPlayAgain: (() -> Unit)?, onHome: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(if (iWon) "You win!" else "$winner wins") },
        text = { Text(if (iWon) "Your hand is empty. Well played!" else "Better luck next round.") },
        confirmButton = {
            if (onPlayAgain != null) Button(onClick = onPlayAgain) { Text("Play again") }
        },
        dismissButton = { TextButton(onClick = onHome) { Text("Home") } },
    )
}

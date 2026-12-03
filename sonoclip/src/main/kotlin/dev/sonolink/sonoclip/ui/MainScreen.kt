package dev.sonolink.sonoclip.ui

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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sonolink.sonoclip.domain.GroupStatus
import dev.sonolink.sonoclip.domain.HistoryEntry

/** Everything the main screen draws. */
class MainState(
    val status: GroupStatus,
    val micGranted: Boolean,
    val sending: SendingView?,
    val entries: List<HistoryEntry>,
    val volumeHint: String?,
    val nowMs: Long,
)

/** Callbacks of the main screen. */
class MainActions(
    val onShare: () -> Unit,
    val onCancel: () -> Unit,
    val onCopy: (HistoryEntry) -> Unit,
    val onSettings: () -> Unit,
    val onAllowMic: () -> Unit,
)

/** Main screen: group status, Share button, progress and history. */
@Composable
fun MainScreen(state: MainState, actions: MainActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                "SonoClip",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = actions.onSettings) { Text("Settings") }
        }
        Spacer(Modifier.height(12.dp))
        if (!state.micGranted) {
            PermissionCard(actions.onAllowMic)
        } else {
            StatusCard(state.status)
        }
        state.volumeHint?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
        }
        Spacer(Modifier.height(20.dp))
        val sending = state.sending
        if (sending == null) {
            Button(
                onClick = actions.onShare,
                enabled = state.micGranted,
                modifier = Modifier.fillMaxWidth().height(64.dp),
            ) { Text("Share clipboard", style = MaterialTheme.typography.titleMedium) }
        } else {
            LinearProgressIndicator(progress = { sending.fraction }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                Text(sending.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = actions.onCancel) { Text("Cancel") }
            }
        }
        Spacer(Modifier.height(24.dp))
        Text("Received", style = MaterialTheme.typography.titleMedium)
        if (state.entries.isEmpty()) {
            Text(
                "Texts shared by the phones of your group appear here. Nothing is saved on the phone.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            items(state.entries) { entry -> HistoryRow(entry, state.nowMs, actions.onCopy) }
        }
    }
}

@Composable
private fun StatusCard(status: GroupStatus) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(16.dp)) {
            if (ClipPresenter.searching(status)) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(12.dp))
            }
            if (ClipPresenter.locked(status)) {
                Text(
                    "\uD83D\uDD12",
                    modifier = Modifier.padding(end = 8.dp).semantics { contentDescription = "Group code set" },
                )
            }
            Text(ClipPresenter.statusText(status), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun PermissionCard(onAllow: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Microphone needed", style = MaterialTheme.typography.titleMedium)
            Text(ClipPresenter.PERMISSION_TEXT, modifier = Modifier.padding(vertical = 8.dp))
            Button(onClick = onAllow) { Text("Allow microphone") }
        }
    }
}

@Composable
private fun HistoryRow(entry: HistoryEntry, nowMs: Long, onCopy: (HistoryEntry) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${entry.from} \u00b7 ${ClipPresenter.relativeTime(nowMs, entry.atMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Text(entry.displayText, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = { onCopy(entry) }) { Text("Copy") }
        }
    }
}

/** Confirmation before a long or sensitive share. */
@Composable
fun ConfirmDialog(pending: PendingConfirm, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pending.title) },
        text = { Text(pending.text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Share") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

package app.sandesh.ui

import app.sandesh.byRegion
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sandesh.R
import kotlinx.coroutines.launch
import app.sandesh.data.Contacts
import app.sandesh.data.Conversation

/**
 * Chats that look like scams. Nothing here was deleted: "Not spam" puts a chat back in its tab
 * for good, and the user decides whether to delete. Tapping a chat opens it as usual.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpamScreen(
    chats: List<Conversation>,
    onBack: () -> Unit,
    onOpen: (Conversation) -> Unit,
    onNotSpam: (Conversation) -> Unit,
    onDeleteAll: (Set<Long>) -> Unit,
    deleteToBin: Boolean = false,
    onUndoNotSpam: () -> Unit = {},
) {
    var confirmDelete by remember { mutableStateOf(false) }
    val snackbar = remember { androidx.compose.material3.SnackbarHostState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val notSpam: (Conversation) -> Unit = { c ->
        onNotSpam(c)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar("Moved back to your inbox", actionLabel = "Undo", duration = androidx.compose.material3.SnackbarDuration.Long)
            if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) onUndoNotSpam()
        }
    }
    androidx.activity.compose.BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Spam") },
                navigationIcon = { IconButton(onClick = onBack) { Sym(R.drawable.sym_arrow_back, "Back") } },
                actions = {
                    if (chats.isNotEmpty()) TextButton(onClick = { confirmDelete = true }) { Text("Delete all") }
                },
            )
        },
        snackbarHost = { androidx.compose.material3.SnackbarHost(snackbar) },
    ) { padding ->
        if (chats.isEmpty()) {
            EmptyState(R.drawable.sym_verified_user, "No spam", "Messages that look like scams, and chats you move here, will wait here silently.", Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "These look like scams (${byRegion("fake KYC or electricity warnings", "fake toll, package or bank notices")}, prizes, job offers), or come from senders you moved here. " +
                        "They arrive silently. Never share ${byRegion("an OTP", "a code")} or click their links.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            items(chats, key = { it.threadId }) { c -> SpamCard(c, { onOpen(c) }, { notSpam(c) }) }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        icon = { Sym(R.drawable.sym_delete, null) },
        title = { Text(if (chats.size == 1) "Delete this chat?" else "Delete all ${chats.size} spam chats?") },
        text = { Text(if (deleteToBin) "They'll wait in Recently deleted for 30 days, in case you change your mind." else "Their messages will be removed from this phone.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; onDeleteAll(chats.map { it.threadId }.toSet()) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun SpamCard(c: Conversation, onOpen: () -> Unit, onNotSpam: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val name = Contacts.displayName(context, c.address)
    Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.clickable(onClick = onOpen).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(c.address, name, c.category, size = 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Sym(R.drawable.sym_report, null, Modifier.size(16.dp), colors.error)
                        Spacer(Modifier.width(4.dp))
                        Text(c.spamReason.orEmpty(), style = MaterialTheme.typography.labelLarge, color = colors.error)
                    }
                }
                Text(shortTime(c.date), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            Spacer(Modifier.height(10.dp))
            Text(c.snippet, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onNotSpam) { Text("Not spam") }
                OutlinedButton(onClick = onOpen) { Text("Open") }
            }
        }
    }
}

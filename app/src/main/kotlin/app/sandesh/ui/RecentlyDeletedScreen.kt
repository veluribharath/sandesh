package app.sandesh.ui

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
import app.sandesh.data.Contacts
import app.sandesh.data.DeletedChat
import app.sandesh.data.RecentlyDeleted

/**
 * Deleted chats wait here for 30 days. Restore puts them back in the inbox with their original
 * dates; Delete forever (or the 30 days running out) removes them from the phone for good.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentlyDeletedScreen(
    chats: List<DeletedChat>,
    onBack: () -> Unit,
    onRestore: (DeletedChat) -> Unit,
    onDeleteForever: (DeletedChat) -> Unit,
    onEmpty: () -> Unit,
    now: Long = System.currentTimeMillis(),
) {
    var confirmEmpty by remember { mutableStateOf(false) }
    var confirmOne by remember { mutableStateOf<DeletedChat?>(null) }
    androidx.activity.compose.BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Recently deleted") },
                navigationIcon = { IconButton(onClick = onBack) { Sym(R.drawable.sym_arrow_back, "Back") } },
                actions = { if (chats.isNotEmpty()) TextButton(onClick = { confirmEmpty = true }) { Text("Empty") } },
            )
        },
    ) { padding ->
        if (chats.isEmpty()) {
            EmptyState(
                R.drawable.sym_delete, "Nothing here",
                "Chats you delete wait here for ${RecentlyDeleted.KEEP_DAYS} days, so you can put them back.",
                Modifier.padding(padding),
            )
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "Deleted chats stay here for ${RecentlyDeleted.KEEP_DAYS} days, then go for good. They're kept on this phone only.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            items(chats, key = { it.batch }) { c -> DeletedCard(c, now, { onRestore(c) }, { confirmOne = c }) }
        }
    }
    if (confirmEmpty) AlertDialog(
        onDismissRequest = { confirmEmpty = false },
        icon = { Sym(R.drawable.sym_delete, null) },
        title = { Text("Delete everything here for good?") },
        text = { Text("These messages can't be brought back afterwards.") },
        confirmButton = { TextButton(onClick = { confirmEmpty = false; onEmpty() }) { Text("Delete forever") } },
        dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Cancel") } },
    )
    confirmOne?.let { c ->
        AlertDialog(
            onDismissRequest = { confirmOne = null },
            icon = { Sym(R.drawable.sym_delete, null) },
            title = { Text(if (c.messages == 1) "Delete this message for good?" else "Delete these ${c.messages} messages for good?") },
            text = { Text("They can't be brought back afterwards.") },
            confirmButton = { TextButton(onClick = { confirmOne = null; onDeleteForever(c) }) { Text("Delete forever") } },
            dismissButton = { TextButton(onClick = { confirmOne = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DeletedCard(c: DeletedChat, now: Long, onRestore: () -> Unit, onDeleteForever: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val group = c.address.contains(", ")
    val name = if (group) c.address.split(", ").joinToString(", ") { Contacts.displayName(context, it) } else Contacts.displayName(context, c.address)
    val left = c.daysLeft(now)
    Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(c.address, name, c.category, size = 44.dp, group = group)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        (if (c.messages == 1) "1 message" else "${c.messages} messages") + " · deleted " + deletedWhen(c.deletedAt, now),
                        style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(c.snippet, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = onRestore) {
                    Sym(R.drawable.sym_restore_from_trash, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Restore")
                }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onDeleteForever) { Text("Delete forever", color = colors.error) }
                Spacer(Modifier.weight(1f))
                Text(
                    if (left <= 1) "Last day" else "$left days left",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (left <= 3) colors.error else colors.onSurfaceVariant,
                )
            }
        }
    }
}

private fun deletedWhen(at: Long, now: Long): String {
    val a = java.util.Calendar.getInstance().apply { timeInMillis = at }
    val b = java.util.Calendar.getInstance().apply { timeInMillis = now }
    return when (val d = daysBetween(a, b)) {
        0 -> "today"
        1 -> "yesterday"
        else -> "$d days ago"
    }
}

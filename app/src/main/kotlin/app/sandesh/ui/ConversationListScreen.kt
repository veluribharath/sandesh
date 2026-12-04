package app.sandesh.ui

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import app.sandesh.data.Blocking
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sandesh.core.Category
import app.sandesh.core.OtpExtractor
import app.sandesh.data.Contacts
import app.sandesh.data.Conversation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationListScreen(
    conversations: List<Conversation>?,
    searchHits: Set<Long>?,
    onSearch: (String) -> Unit,
    onOpen: (Conversation) -> Unit,
    onCompose: () -> Unit,
    onFinance: () -> Unit,
) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(Category.PERSONAL) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }

    val counts = remember(conversations) {
        conversations.orEmpty().filter { it.unread > 0 }.groupingBy { it.category }.eachCount()
    }
    val shown = remember(conversations, tab, searching, query, searchHits) {
        val all = conversations.orEmpty()
        if (searching && query.isNotBlank()) {
            all.filter {
                searchHits.orEmpty().contains(it.threadId) ||
                    Contacts.displayName(context, it.address).contains(query, ignoreCase = true)
            }
        } else all.filter { it.category == tab }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        if (searching) TextField(
                            value = query,
                            onValueChange = { query = it; onSearch(it) },
                            placeholder = { Text("Search messages") },
                            singleLine = true,
                        ) else Text("Sandesh")
                    },
                    actions = {
                        IconButton(onClick = { searching = !searching; query = ""; onSearch("") }) {
                            Icon(if (searching) Icons.Default.Close else Icons.Default.Search, "Search")
                        }
                        TextButton(onClick = onFinance) { Text("₹ Finance") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Blocked numbers") },
                                    onClick = {
                                        menu = false
                                        Blocking.manageIntent(context)?.let { runCatching { context.startActivity(it) } }
                                    },
                                )
                            }
                        }
                    },
                )
                if (!searching) {
                    ScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 8.dp) {
                        Category.entries.forEach { c ->
                            Tab(
                                selected = tab == c,
                                onClick = { tab = c },
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(c.label)
                                        counts[c]?.let { Badge(Modifier.padding(start = 6.dp)) { Text("$it") } }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onCompose,
                icon = { Icon(Icons.Default.Edit, null) },
                text = { Text("New message") },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                conversations == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                shown.isEmpty() -> Text("Nothing here", Modifier.align(Alignment.Center))
                else -> LazyColumn {
                    items(shown, key = { it.threadId }) { conv ->
                        ConversationRow(conv) { onOpen(conv) }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationRow(conv: Conversation, onClick: () -> Unit) {
    val context = LocalContext.current
    val unread = conv.unread > 0
    val otp = if (conv.category == Category.OTP) OtpExtractor.extract(conv.snippet) else null
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                conv.recipients.joinToString(", ") { Contacts.displayName(context, it) },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                DateUtils.getRelativeTimeSpanString(conv.date).toString(),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        if (otp != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(otp, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                CopyButton(otp)
            }
        }
        Text(
            conv.snippet,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

package app.sandesh.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sandesh.R
import app.sandesh.core.Category
import app.sandesh.core.Direction
import app.sandesh.core.FinanceParser
import app.sandesh.core.OtpExtractor
import app.sandesh.data.Contacts
import app.sandesh.data.Conversation
import kotlinx.coroutines.launch

@Composable
fun ConversationListScreen(
    conversations: List<Conversation>?,
    searchHits: Set<Long>?,
    onSearch: (String) -> Unit,
    onOpen: (Conversation) -> Unit,
    onCompose: () -> Unit,
    bottomBar: @Composable () -> Unit = {},
    initialTab: Category = Category.PERSONAL,
    onDeleteThreads: (Set<Long>) -> Unit = {},
    onMarkRead: (Set<Long>) -> Unit = {},
    initialSelection: Set<Long> = emptySet(),
    onMoveToCategory: (List<Conversation>, Category?) -> Unit = { _, _ -> },
    onUndoMove: () -> Unit = {},
    initialPicker: Boolean = false,
    onOpenSpam: () -> Unit = {},
) {
    val context = LocalContext.current
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val pager = rememberPagerState(initialPage = initialTab.ordinal) { Category.entries.size }
    val scope = rememberCoroutineScope()
    val tab = Category.entries[pager.currentPage]
    // Long-press a chat to select it; tap others to add them. Back clears the selection.
    var selected by remember { mutableStateOf(initialSelection) }
    var confirmDelete by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(initialPicker) }
    val snackbar = remember { SnackbarHostState() }
    val selecting = selected.isNotEmpty()
    androidx.activity.compose.BackHandler(enabled = selecting) { selected = emptySet() }
    val toggle: (Conversation) -> Unit = { c -> selected = if (c.threadId in selected) selected - c.threadId else selected + c.threadId }
    val open: (Conversation) -> Unit = { c -> if (selecting) toggle(c) else onOpen(c) }

    // Likely scams stay out of the tabs; they wait in the Spam folder.
    val inbox = remember(conversations) { conversations.orEmpty().filterNot { it.isSpam } }
    val spamCount = remember(conversations) { conversations.orEmpty().count { it.isSpam } }
    val unreadByTab = remember(inbox) {
        inbox.filter { it.unread > 0 }.groupingBy { it.category }.eachCount()
    }
    val byTab = remember(inbox) { inbox.groupBy { it.category } }
    val searchResults = remember(conversations, query, searchHits) {
        if (query.isBlank()) emptyList()
        else conversations.orEmpty().filter {
            searchHits.orEmpty().contains(it.threadId) ||
                it.recipients.any { r -> Contacts.displayName(context, r).contains(query, ignoreCase = true) }
        }
    }
    // The FAB shrinks to an icon while scrolling down a long list.
    val listStates = Category.entries.associateWith { rememberLazyListState() }
    val expandedFab by remember { derivedStateOf { listStates.getValue(tab).firstVisibleItemIndex == 0 } }

    Scaffold(
        topBar = {
            if (selecting) SelectionBar(
                count = selected.size,
                onClose = { selected = emptySet() },
                onDelete = { confirmDelete = true },
                onMarkRead = { onMarkRead(selected); selected = emptySet() },
                onMove = { picking = true },
            ) else Column(Modifier.statusBarsPadding()) {
                SearchPill(
                    searching = searching,
                    query = query,
                    onStart = { searching = true },
                    onQuery = { query = it; onSearch(it) },
                    onClose = { searching = false; query = ""; onSearch("") },
                )
                AnimatedVisibility(!searching, enter = fadeIn(), exit = fadeOut()) {
                    CategoryChips(
                        selected = tab,
                        unread = unreadByTab,
                        onSelect = { scope.launch { pager.animateScrollToPage(it.ordinal) } },
                        spamCount = spamCount,
                        onOpenSpam = onOpenSpam,
                    )
                }
            }
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (!searching && !selecting) ExtendedFloatingActionButton(
                onClick = onCompose,
                expanded = expandedFab,
                icon = { Sym(R.drawable.sym_edit, null) },
                text = { Text("New message") },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        },
    ) { padding ->
        if (confirmDelete) androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            icon = { Sym(R.drawable.sym_delete, null) },
            title = { Text(if (selected.size == 1) "Delete this conversation?" else "Delete ${selected.size} conversations?") },
            text = { Text("All their messages will be removed from this phone.") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmDelete = false; onDeleteThreads(selected); selected = emptySet()
                }) { Text("Delete") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
        if (picking) {
            val chats = conversations.orEmpty().filter { it.threadId in selected }
            MoveToCategoryDialog(
                chats = chats,
                onDismiss = { picking = false },
                onPick = { to ->
                    picking = false
                    selected = emptySet()
                    if (chats.isEmpty()) return@MoveToCategoryDialog
                    onMoveToCategory(chats, to)
                    val what = if (chats.size == 1) "Chat" else "${chats.size} chats"
                    val message = if (to == null) "$what back to automatic sorting" else "$what moved to ${to.label}"
                    scope.launch {
                        snackbar.currentSnackbarData?.dismiss()
                        val result = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Long)
                        if (result == SnackbarResult.ActionPerformed) onUndoMove()
                    }
                },
            )
        }
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                conversations == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                searching -> when {
                    query.isBlank() -> EmptyState(R.drawable.sym_search, "Search your messages", "Type a name, a number or any word from a message.")
                    searchResults.isEmpty() -> EmptyState(R.drawable.sym_search, "No matches", "Nothing found for “$query”.")
                    else -> ConversationList(searchResults, rememberLazyListState(), showCategory = true, selected, open, toggle)
                }
                else -> HorizontalPager(
                    pager,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 1,
                    verticalAlignment = Alignment.Top,
                ) { page ->
                    val category = Category.entries[page]
                    val list = byTab[category].orEmpty()
                    if (list.isEmpty()) EmptyForCategory(category)
                    else ConversationList(list, listStates.getValue(category), showCategory = false, selected, open, toggle)
                }
            }
        }
    }
}

@Composable
private fun SearchPill(
    searching: Boolean,
    query: String,
    onStart: () -> Unit,
    onQuery: (String) -> Unit,
    onClose: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(searching) { if (searching) runCatching { focus.requestFocus() } }
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .heightIn(min = 56.dp)
            .clip(CircleShape)
            .clickable(enabled = !searching, role = Role.Button, onClick = onStart),
    ) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (searching) {
                IconButton(onClick = onClose) { Sym(R.drawable.sym_arrow_back, "Close search") }
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(
                        "Search messages", style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    BasicTextField(
                        value = query,
                        onValueChange = onQuery,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Sym(R.drawable.sym_close, "Clear") }
            } else {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Sym(R.drawable.sym_search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    "Search messages",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                SandeshMark()
            }
        }
    }
}

/** The app's name as a small coloured mark at the end of the search bar. */
@Composable
private fun SandeshMark() {
    Box(
        Modifier.padding(end = 4.dp).size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center,
    ) {
        Text("स", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun CategoryChips(
    selected: Category,
    unread: Map<Category, Int>,
    onSelect: (Category) -> Unit,
    spamCount: Int = 0,
    onOpenSpam: () -> Unit = {},
) {
    val rowState = rememberLazyListState()
    LaunchedEffect(selected) { rowState.animateScrollToItem(maxOf(0, selected.ordinal - 1)) }
    LazyRow(
        state = rowState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(bottom = 4.dp),
    ) {
        items(Category.entries) { c ->
            val isSelected = c == selected
            val bg by animateColorAsState(
                if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface, label = "chip",
            )
            val fg = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
            val count = unread[c] ?: 0
            Row(
                Modifier
                    .heightIn(min = 44.dp)
                    .clip(CircleShape)
                    .background(bg)
                    .then(if (isSelected) Modifier else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                    .clickable(role = Role.Tab) { onSelect(c) }
                    .semantics { contentDescription = c.label + if (count > 0) ", $count unread" else "" }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Sym(c.icon(), null, Modifier.size(20.dp), fg)
                Spacer(Modifier.width(8.dp))
                Text(c.label, style = MaterialTheme.typography.labelLarge, color = fg)
                if (count > 0) {
                    Spacer(Modifier.width(8.dp))
                    CountBadge(count)
                }
            }
        }
        if (spamCount > 0) item {
            Row(
                Modifier
                    .heightIn(min = 44.dp)
                    .clip(CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    .clickable(role = Role.Button, onClick = onOpenSpam)
                    .semantics { contentDescription = "Spam, $spamCount chats" }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Sym(R.drawable.sym_report, null, Modifier.size(20.dp), MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(8.dp))
                Text("Spam $spamCount", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CountBadge(count: Int) {
    Box(
        Modifier.heightIn(min = 22.dp).widthIn(min = 22.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 99) "99+" else "$count",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimary,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun ConversationList(
    list: List<Conversation>,
    state: androidx.compose.foundation.lazy.LazyListState,
    showCategory: Boolean,
    selected: Set<Long>,
    onOpen: (Conversation) -> Unit,
    onLongPress: (Conversation) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp)) {
        items(list, key = { it.threadId }) { conv ->
            ConversationRow(
                conv, showCategory, conv.threadId in selected, Modifier.animateItem(),
                onClick = { onOpen(conv) }, onLongClick = { onLongPress(conv) },
            )
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(
    conv: Conversation,
    showCategory: Boolean,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    val unread = conv.unread > 0
    val name = conv.recipients.joinToString(", ") { Contacts.displayName(context, it) }
    val otp = if (conv.category == Category.OTP) OtpExtractor.extract(conv.snippet) else null
    val tx = if (conv.category == Category.TRANSACTIONS) FinanceParser.parse(conv.address, conv.snippet) else null
    val colors = MaterialTheme.colorScheme

    Row(
        modifier
            .fillMaxWidth()
            .background(if (selected) colors.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select")
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (selected) Box(
            Modifier.size(52.dp).clip(CircleShape).background(colors.primary),
            contentAlignment = Alignment.Center,
        ) { Sym(R.drawable.sym_check, "Selected", tint = colors.onPrimary) }
        else Avatar(conv.address, name, conv.category, size = 52.dp, group = conv.isGroup)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    shortTime(conv.date),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (unread) colors.primary else colors.onSurfaceVariant,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                )
            }
            if (showCategory) {
                Text(conv.category.label, style = MaterialTheme.typography.labelMedium, color = colors.primary)
            }
            if (otp != null) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                    OtpCode(otp, Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(12.dp))
                    CopyButton(otp)
                }
            }
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    conv.snippet,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (unread) colors.onSurface else colors.onSurfaceVariant,
                    fontWeight = if (unread) FontWeight.Medium else FontWeight.Normal,
                    modifier = Modifier.weight(1f),
                )
                if (unread) {
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.padding(top = 2.dp)) { CountBadge(conv.unread) }
                }
            }
            if (tx != null) {
                Spacer(Modifier.height(6.dp))
                AmountChip(tx.amount, tx.direction)
            }
        }
    }
}

/** The code in big, spaced digits, easy to read out over the phone. */
@Composable
fun OtpCode(code: String, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.small, modifier = modifier) {
        Text(
            code.chunked(if (code.length > 4) 3 else 2).joinToString(" "),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            maxLines = 1,
        )
    }
}

@Composable
fun AmountChip(amount: Double, direction: Direction) {
    val extra = LocalSandeshColors.current
    val (sign, color, label) = when (direction) {
        Direction.DEBIT -> Triple("− ", extra.moneyOut, "Paid")
        Direction.CREDIT -> Triple("+ ", extra.moneyIn, "Received")
        Direction.TRANSFER -> Triple("", MaterialTheme.colorScheme.onSurfaceVariant, "Transfer")
    }
    Surface(color = color.copy(alpha = 0.12f), shape = CircleShape) {
        Text(
            "$label  $sign${amount.inr()}",
            style = MaterialTheme.typography.labelLarge,
            color = color,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun EmptyForCategory(c: Category) = when (c) {
    Category.PERSONAL -> EmptyState(R.drawable.sym_chat, "No messages yet", "Messages from family and friends will show up here.")
    Category.TRANSACTIONS -> EmptyState(R.drawable.sym_account_balance, "No bank messages", "Bank, UPI and card alerts are sorted here automatically.")
    Category.OTP -> EmptyState(R.drawable.sym_password, "No OTPs right now", "New codes appear here and in the notification, with a Copy button.")
    Category.PROMOTIONS -> EmptyState(R.drawable.sym_sell, "No offers", "Promotional messages are kept here, out of your way, and arrive silently.")
}

/**
 * Picks the right tab for the selected chats when the automatic sorting got it wrong.
 * The choice is remembered per sender, so their new messages land there too.
 */
@Composable
internal fun MoveToCategoryDialog(
    chats: List<Conversation>,
    onDismiss: () -> Unit,
    onPick: (Category?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val current = chats.map { it.category }.toSet()
    val anyOverridden = chats.any { it.overridden }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Sym(R.drawable.sym_drive_file_move, null) },
        title = { Text(if (chats.size == 1) "Move this chat to" else "Move ${chats.size} chats to") },
        text = {
            Column {
                Text(
                    "New messages from ${if (chats.size == 1) "this sender" else "these senders"} will go there too.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                Category.entries.forEach { c ->
                    val isCurrent = current == setOf(c)
                    PickerRow(c.icon(), c.label, if (isCurrent) "Here now" else null, isCurrent) { onPick(c) }
                }
                if (anyOverridden) {
                    androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    PickerRow(R.drawable.sym_auto_mode, "Automatic", "Let Sandesh sort ${if (chats.size == 1) "it" else "them"} again", false) { onPick(null) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PickerRow(icon: Int, label: String, detail: String?, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(if (selected) colors.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(enabled = !selected, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Sym(icon, null, tint = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium, color = if (selected) colors.onSecondaryContainer else colors.onSurface)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (selected) Sym(R.drawable.sym_check, null, tint = colors.onSecondaryContainer)
    }
}

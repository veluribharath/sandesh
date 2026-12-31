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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.sandesh.R
import app.sandesh.core.Category
import app.sandesh.core.Direction
import app.sandesh.core.NumberSearch
import app.sandesh.data.Contacts
import app.sandesh.data.Conversation
import app.sandesh.data.SpamFilter
import app.sandesh.data.Message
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
    found: List<Message> = emptyList(),
    starred: List<Message> = emptyList(),
    onOpenMessage: (Message) -> Unit = {},
    initialQuery: String? = null,
    /** Message-level search with Starred; when off, search lists matching chats as before. */
    newSearch: Boolean = false,
    /** When the Spam folder was last opened: older spam no longer shows the banner. */
    spamSeenAt: Long = 0L,
    /** Deleting moves chats to Recently deleted (and offers Undo) instead of removing them for good. */
    deleteToBin: Boolean = false,
    initialConfirmDelete: Boolean = false,
    onUndoDelete: () -> Unit = {},
    /** Optional callback that invokes its lambda only after moving to Recently deleted succeeds. */
    onDeleteThreadsToBin: ((Set<Long>, (Int) -> Unit) -> Unit)? = null,
    /** Pinned chats' thread ids, kept at the top of their tab; null when pinning is switched off. */
    pinned: Set<Long>? = null,
    onTogglePin: (Set<Long>) -> Unit = {},
    /** Where the inbox was left, to come back to it; null keeps the old behaviour (Personal, top, no search). */
    place: InboxPlace? = null,
    /** Show the one-time "press and hold" tip. */
    longPressTip: Boolean = false,
    onDismissTip: () -> Unit = {},
    /** A Mark all read button at the top of a tab that has unread chats. */
    markAllRead: Boolean = false,
    tabStyle: TabStyle = TabStyle.SCROLL,
    /** Hides the chats' senders in the Spam folder; null hides the button. */
    onMoveToSpam: ((List<Conversation>) -> Unit)? = null,
    onUndoSpam: () -> Unit = {},
    /** A one-time snackbar to show on arrival, e.g. after "Move to spam" in a chat. */
    notice: InboxNotice? = null,
    onNoticeShown: () -> Unit = {},
    /** The half-written message to a chat's address, if there is one. */
    draftOf: (String) -> String? = { null },
) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val restoredQuery = initialQuery ?: place?.query
    var searching by rememberSaveable { mutableStateOf(restoredQuery != null) }
    var query by rememberSaveable { mutableStateOf(restoredQuery.orEmpty()) }
    val pager = rememberPagerState(initialPage = (place?.tab ?: initialTab).ordinal) { Category.entries.size }
    val scope = rememberCoroutineScope()
    val tab = Category.entries[pager.currentPage]
    // Long-press a chat to select it; tap others to add them. Back clears the selection.
    var selected by remember { mutableStateOf(initialSelection) }
    var confirmDelete by remember { mutableStateOf(initialConfirmDelete) }
    var picking by remember { mutableStateOf(initialPicker) }
    val snackbar = remember { SnackbarHostState() }
    val selecting = selected.isNotEmpty()
    fun showUndo(message: String, onUndo: () -> Unit) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        val result = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) onUndo()
    }
    LaunchedEffect(notice) {
        val n = notice ?: return@LaunchedEffect
        onNoticeShown()
        showUndo(n.message, n.onUndo)
    }
    // Spam goes by sender, so group chats can't be moved there.
    val moveToSpam: ((List<Conversation>) -> Unit)? = onMoveToSpam?.takeIf {
        conversations.orEmpty().any { it.threadId in selected && !SpamFilter.isGroup(it.address) }
    }?.let { move ->
        { all ->
            val chats = all.filterNot { SpamFilter.isGroup(it.address) }
            val groups = all.size - chats.size
            selected = emptySet()
            if (chats.isNotEmpty()) {
                move(chats)
                haptics.confirm()
                val what = (if (chats.size == 1) "Chat" else "${chats.size} chats") + " moved to Spam"
                showUndo(if (groups == 0) what else "$what. Group chats stay.", onUndoSpam)
            }
        }
    }
    androidx.activity.compose.BackHandler(enabled = selecting || searching) {
        if (selecting) selected = emptySet()
        else { searching = false; query = ""; onSearch("") }
    }
    val toggle: (Conversation) -> Unit = { c ->
        // Someone who found press-and-hold on their own doesn't need the tip.
        if (selected.isEmpty() && longPressTip) onDismissTip()
        selected = if (c.threadId in selected) selected - c.threadId else selected + c.threadId
    }
    val open: (Conversation) -> Unit = { c -> if (selecting) toggle(c) else onOpen(c) }

    // Likely scams stay out of the tabs; they wait in the Spam folder.
    val inbox = remember(conversations) { conversations.orEmpty().filterNot { it.isSpam } }
    val spamCount = remember(conversations) { conversations.orEmpty().count { it.isSpam } }
    val newSpam = remember(conversations, spamSeenAt) { conversations.orEmpty().count {
        // Only what Sandesh hid on its own: chats you moved to Spam yourself need no announcing.
        it.isSpam && it.spamReason != SpamFilter.REPORTED_REASON && it.spamReason != SpamFilter.BLOCKED_REASON && it.unread > 0 && it.date > spamSeenAt
    } }
    val unreadByTab = remember(inbox) {
        inbox.filter { it.unread > 0 }.groupingBy { it.category }.eachCount()
    }
    // Pinned chats first, newest first among them; the rest keep their order by date.
    val byTab = remember(inbox, pinned) {
        inbox.groupBy { it.category }.mapValues { (_, list) -> pinnedFirst(list, pinned) }
    }
    // The original search: chats with a matching name, or any message with the words.
    val searchResults = remember(conversations, query, searchHits) {
        if (query.isBlank()) emptyList()
        else conversations.orEmpty().filter {
            searchHits.orEmpty().contains(it.threadId) || it.recipients.any { r -> NumberSearch.isPhone(query, r) } ||
                (it.name?.let { n -> NumberSearch.inName(query, n) } ?: it.recipients.any { r -> NumberSearch.inName(query, Contacts.displayName(context, r)) })
        }
    }
    // Search finds chats by name or number, and every single message that has the words.
    val chatsByName = remember(conversations, query) {
        if (query.isBlank()) emptyList()
        else conversations.orEmpty().filter {
            it.recipients.any { r -> if (NumberSearch.isPhoneAddress(r)) NumberSearch.isPhone(query, r) else r.contains(query, ignoreCase = true) } ||
                (it.name?.let { n -> NumberSearch.inName(query, n) } ?: it.recipients.any { r -> NumberSearch.inName(query, Contacts.displayName(context, r)) })
        }
    }
    // The FAB shrinks to an icon while scrolling down a long list.
    val listStates = Category.entries.associateWith { c ->
        val at = place?.scroll?.get(c)
        rememberLazyListState(at?.first ?: 0, at?.second ?: 0)
    }
    val searchList = rememberLazyListState(place?.searchScroll?.first ?: 0, place?.searchScroll?.second ?: 0)
    // Coming back to a search: run it again, so the results reflect any new messages.
    LaunchedEffect(Unit) { if (place != null && !restoredQuery.isNullOrBlank()) onSearch(restoredQuery) }
    // Leaving for a chat (or another tab of the app): remember where we were.
    DisposableEffect(place) {
        onDispose {
            place?.tab = Category.entries[pager.currentPage]
            place?.query = if (searching) query else null
            place?.searchScroll = if (searching) searchList.firstVisibleItemIndex to searchList.firstVisibleItemScrollOffset else 0 to 0
            place?.scroll?.clear()
            listStates.forEach { (c, st) -> place?.scroll?.set(c, st.firstVisibleItemIndex to st.firstVisibleItemScrollOffset) }
        }
    }
    val expandedFab by remember(listStates, pager) {
        derivedStateOf { listStates.getValue(Category.entries[pager.currentPage]).firstVisibleItemIndex == 0 }
    }

    Scaffold(
        topBar = {
            if (selecting) SelectionBar(
                count = selected.size,
                onClose = { selected = emptySet() },
                onDelete = { confirmDelete = true },
                onMarkRead = { onMarkRead(selected); selected = emptySet() },
                onMove = { picking = true },
                onPin = if (pinned == null) null else ({ onTogglePin(selected); haptics.confirm(); selected = emptySet() }),
                allPinned = pinned != null && selected.all { it in pinned },
                onSpam = moveToSpam?.let { m -> { m(conversations.orEmpty().filter { it.threadId in selected }) } },
            ) else Column(Modifier.statusBarsPadding()) {
                SearchPill(
                    searching = searching,
                    query = query,
                    onStart = { searching = true },
                    onQuery = { query = it; onSearch(it) },
                    onClose = { searching = false; query = ""; onSearch("") },
                    spamCount = if (tabStyle == TabStyle.FIXED) spamCount else 0,
                    onOpenSpam = onOpenSpam,
                )
                AnimatedVisibility(!searching, enter = fadeIn(), exit = fadeOut()) {
                    CategoryChips(
                        selected = tab,
                        unread = unreadByTab,
                        onSelect = { scope.launch { pager.animateScrollToPage(it.ordinal) } },
                        spamCount = spamCount,
                        onOpenSpam = onOpenSpam,
                        style = tabStyle,
                    )
                }
                // New scam texts arrive silently, so say so where it can't be missed.
                AnimatedVisibility(!searching && newSpam > 0) { SpamBanner(newSpam, onOpenSpam) }
                AnimatedVisibility(!searching && longPressTip && inbox.isNotEmpty()) { LongPressTip(onDismissTip) }
            }
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (!searching && !selecting) ExtendedFloatingActionButton(
                onClick = onCompose,
                expanded = expandedFab,
                icon = { Sym(R.drawable.sym_edit, if (expandedFab) null else "New message") },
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
            text = { Text(if (deleteToBin) (if (selected.size == 1) "It" else "They") + " will wait in Recently deleted for 30 days, in case you change your mind." else "All their messages will be removed from this phone.") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmDelete = false
                    val ids = selected
                    selected = emptySet()
                    val showUndo: (Int) -> Unit = { moved ->
                        scope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            val what = if (moved == 1) "Chat" else "$moved chats"
                            val result = snackbar.showSnackbar("$what moved to Recently deleted", actionLabel = "Undo", duration = SnackbarDuration.Long)
                            if (result == SnackbarResult.ActionPerformed) onUndoDelete()
                        }
                    }
                    haptics.confirm()
                    if (deleteToBin && onDeleteThreadsToBin != null) {
                        onDeleteThreadsToBin(ids, showUndo)
                    } else {
                        onDeleteThreads(ids)
                        if (deleteToBin) showUndo(ids.size)
                    }
                }) { Text("Delete") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
        if (picking) {
            val chats = conversations.orEmpty().filter { it.threadId in selected }
            MoveToCategoryDialog(
                chats = chats,
                onDismiss = { picking = false },
                onSpam = moveToSpam?.let { m -> { picking = false; m(chats) } },
                onPick = { to ->
                    picking = false
                    selected = emptySet()
                    if (chats.isEmpty()) return@MoveToCategoryDialog
                    onMoveToCategory(chats, to)
                    haptics.confirm()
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
                searching && newSearch -> SearchResults(query, chatsByName, found, starred, conversations, selected, open, toggle, onOpenMessage, searchList)
                searching -> when {
                    query.isBlank() -> EmptyState(R.drawable.sym_search, "Search your messages", "Type a name, a number or any word from a message.")
                    searchResults.isEmpty() -> EmptyState(R.drawable.sym_search, "No matches", "Nothing found for \u201c$query\u201d.")
                    else -> ConversationList(searchResults, searchList, showCategory = true, selected, open, toggle)
                }
                else -> HorizontalPager(
                    pager,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 1,
                    verticalAlignment = Alignment.Top,
                ) { page ->
                    val category = Category.entries[page]
                    val list = byTab[category].orEmpty()
                    val unreadHere = list.filter { it.unread > 0 }
                    if (list.isEmpty()) EmptyForCategory(category)
                    else ConversationList(
                        list, listStates.getValue(category), showCategory = false, selected, open, toggle, pinned.orEmpty(), draftOf,
                        header = if (!markAllRead || unreadHere.isEmpty() || selecting) null else ({
                            MarkAllReadRow(unreadHere.size) {
                                onMarkRead(unreadHere.map { it.threadId }.toSet())
                                haptics.confirm()
                                val what = if (unreadHere.size == 1) "1 chat" else "${unreadHere.size} chats"
                                scope.launch {
                                    snackbar.currentSnackbarData?.dismiss()
                                    snackbar.showSnackbar("$what marked as read")
                                }
                            }
                        }),
                    )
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
    spamCount: Int = 0,
    onOpenSpam: () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    // Open the keyboard when the user starts a search, but not when coming back to one that was
    // already open (Back from a result): the keyboard would cover the results they returned to.
    val openedAlreadySearching = remember { searching }
    var firstRun by remember { mutableStateOf(true) }
    LaunchedEffect(searching) {
        val restored = firstRun && openedAlreadySearching
        firstRun = false
        if (searching && !restored) runCatching { focus.requestFocus() }
    }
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
                // With fixed tabs there's no room in the row for Spam, so it waits up here.
                if (spamCount > 0) Box(contentAlignment = Alignment.Center) {
                    IconButton(onClick = onOpenSpam) { Sym(R.drawable.sym_report, "Spam, $spamCount chats", tint = MaterialTheme.colorScheme.error) }
                    Box(Modifier.align(Alignment.TopEnd).offset(x = (-2).dp, y = 2.dp)) { CountBadge(spamCount) }
                }
                if (spamCount > 0) Spacer(Modifier.width(4.dp))
                SandeshMark()
            }
        }
    }
}

/** The app's name as a small coloured mark at the end of the search bar. */
@Composable
private fun SandeshMark() {
    Box(
        Modifier.padding(end = 4.dp).size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Text("स", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleMedium)
    }
}

/**
 * How the four inbox tabs sit under the search bar. SCROLL is the original sideways-scrolling row,
 * which hides OTPs and Deals off the edge at larger text; FIXED gives each tab a quarter of
 * the width, so all four always show.
 */
enum class TabStyle { SCROLL, FIXED }

@Composable
private fun CategoryChips(
    selected: Category,
    unread: Map<Category, Int>,
    onSelect: (Category) -> Unit,
    spamCount: Int = 0,
    onOpenSpam: () -> Unit = {},
    style: TabStyle = TabStyle.SCROLL,
) {
    when (style) {
        TabStyle.SCROLL -> {
            val rowState = rememberLazyListState()
            LaunchedEffect(selected) { rowState.animateScrollToItem(maxOf(0, selected.ordinal - 1)) }
            LazyRow(
                state = rowState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 4.dp),
            ) {
                items(Category.entries) { c -> CategoryChip(c, c == selected, unread[c] ?: 0) { onSelect(c) } }
                if (spamCount > 0) item { SpamChip(spamCount, onOpenSpam) }
            }
        }
        TabStyle.FIXED -> BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 4.dp)) {
            val nameStyle = tabNameStyle(maxWidth / Category.entries.size - 6.dp)
            Row {
                Category.entries.forEach { c -> FixedTab(c, c == selected, unread[c] ?: 0, nameStyle, Modifier.weight(1f)) { onSelect(c) } }
            }
        }
    }
}

/** The tab name style, shrunk for all four alike when the largest text would cut a name off ("Updat…"). */
@Composable
private fun tabNameStyle(room: Dp): TextStyle {
    val style = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val roomPx = with(density) { room.toPx() }
    return remember(style, measurer, density, roomPx) {
        val widest = Category.entries.maxOf { measurer.measure(it.label, style.copy(fontWeight = FontWeight.Bold), maxLines = 1).size.width }
        val scale = roomPx / widest
        // There can be no room at all for a moment, while a split-screen window is being resized.
        if (widest <= roomPx || scale <= 0f) return@remember style
        // Scaled in pixels, because Android enlarges small sp sizes more than big ones. The line shrinks
        // with the letters, or small names would sit in a tall empty row.
        fun TextUnit.shrunk() = with(density) { (toPx() * scale).toSp() }
        style.copy(fontSize = style.fontSize.shrunk(), lineHeight = style.lineHeight.shrunk(), letterSpacing = TextUnit.Unspecified)
    }
}

@Composable
private fun CategoryChip(c: Category, isSelected: Boolean, count: Int, onClick: () -> Unit) {
    val bg by animateColorAsState(
        if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface, label = "chip",
    )
    val fg = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(bg)
            .then(if (isSelected) Modifier else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
            .clickable(role = Role.Tab, onClick = onClick)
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

@Composable
private fun SpamChip(spamCount: Int, onOpenSpam: () -> Unit) {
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

/** One quarter of the width: the icon in a pill (filled when chosen), its unread count on top, the name below. */
@Composable
private fun FixedTab(c: Category, isSelected: Boolean, count: Int, nameStyle: TextStyle, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pill by animateColorAsState(if (isSelected) colors.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent, label = "tab")
    val fg = if (isSelected) colors.onSecondaryContainer else colors.onSurfaceVariant
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = c.label + if (count > 0) ", $count unread" else "" }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 64.dp, height = 36.dp).clip(CircleShape).background(pill), contentAlignment = Alignment.Center) {
                Sym(c.icon(), null, Modifier.size(24.dp), fg)
            }
            if (count > 0) Box(Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-4).dp)) { CountBadge(count) }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            c.label,
            style = nameStyle,
            color = if (isSelected) colors.onSurface else colors.onSurfaceVariant,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
    pinned: Set<Long> = emptySet(),
    draftOf: (String) -> String? = { null },
    header: (@Composable () -> Unit)? = null,
) {
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp)) {
        if (header != null) item(key = "header") { header() }
        items(list, key = { it.threadId }) { conv ->
            ConversationRow(
                conv, showCategory, conv.threadId in selected, Modifier.animateItem(), pinned = conv.threadId in pinned,
                // New texts come first: a draft only takes the line once they've been read.
                draft = if (conv.unread > 0) null else draftOf(conv.address),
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
    pinned: Boolean = false,
    draft: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    val unread = conv.unread > 0
    // Worked out when the inbox loaded (off the main thread), so a row costs nothing to draw.
    val name = conv.name ?: conv.recipients.joinToString(", ") { Contacts.displayName(context, it) }
    val otp = conv.otp
    val tx = conv.tx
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
                if (pinned) {
                    Sym(R.drawable.sym_push_pin, "Pinned", Modifier.size(18.dp), colors.onSurfaceVariant)
                    Spacer(Modifier.width(4.dp))
                }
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
                OtpWithCopy(otp, Modifier.padding(vertical = 6.dp))
            }
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    if (draft == null) androidx.compose.ui.text.AnnotatedString(conv.snippet)
                    else androidx.compose.ui.text.buildAnnotatedString {
                        pushStyle(androidx.compose.ui.text.SpanStyle(color = colors.primary, fontWeight = FontWeight.Bold))
                        append("Draft: ")
                        pop()
                        append(draft)
                    },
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

/** The code and its Copy button, which moves below the code when large text leaves no room beside it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OtpWithCopy(code: String, modifier: Modifier = Modifier) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier,
    ) {
        OtpCode(code, Modifier.align(Alignment.CenterVertically))
        CopyButton(code, Modifier.align(Alignment.CenterVertically))
    }
}

/** The code in big, spaced digits, easy to read out over the phone. Wraps rather than ever hiding a digit. */
@Composable
fun OtpCode(code: String, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.small, modifier = modifier) {
        Text(
            code.chunked(if (code.length > 4) 3 else 2).joinToString(" "),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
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
    Category.TRANSACTIONS -> EmptyState(R.drawable.sym_account_balance, "Nothing here yet", "Bank and UPI alerts, bills, deliveries and government texts are sorted here automatically.")
    Category.OTP -> EmptyState(R.drawable.sym_password, "No OTPs right now", "New codes appear here and in the notification, with a Copy button.")
    Category.PROMOTIONS -> EmptyState(R.drawable.sym_sell, "No deals", "Offers and promotional messages are kept here, out of your way, and arrive silently.")
}

/**
 * A snackbar the inbox shows once when it opens, with Undo. Not a data class on purpose: each
 * notice is new by identity, so two with the same text in a row both show.
 */
class InboxNotice(val message: String, val onUndo: () -> Unit)

/**
 * Picks the right tab for the selected chats when the automatic sorting got it wrong.
 * The choice is remembered per sender, so their new messages land there too.
 */
@Composable
internal fun MoveToCategoryDialog(
    chats: List<Conversation>,
    onDismiss: () -> Unit,
    onPick: (Category?) -> Unit,
    /** Adds a Spam row; null leaves it out. */
    onSpam: (() -> Unit)? = null,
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
                if (onSpam != null) {
                    androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    PickerRow(R.drawable.sym_report, "Spam", "Out of your tabs, with no alerts", false, onSpam)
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

/**
 * What search shows: Starred messages before anything is typed, then chats whose name matches
 * and every message containing the words, newest first, with the words highlighted.
 */
@Composable
private fun SearchResults(
    query: String,
    chats: List<Conversation>,
    found: List<Message>,
    starred: List<Message>,
    conversations: List<Conversation>,
    selected: Set<Long>,
    onOpen: (Conversation) -> Unit,
    onLongPress: (Conversation) -> Unit,
    onOpenMessage: (Message) -> Unit,
    state: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
) {
    val byThread = remember(conversations) { conversations.associateBy { it.threadId } }
    if (query.isBlank() && starred.isEmpty()) {
        EmptyState(
            R.drawable.sym_search, "Search your messages",
            "Type a name, a number or any word from a message.\n\nTo keep a message handy, long-press it in a chat and tap the star. Starred messages show up here.",
        )
        return
    }
    if (query.isNotBlank() && chats.isEmpty() && found.isEmpty()) {
        EmptyState(R.drawable.sym_search, "No matches", "Nothing found for \u201c$query\u201d.")
        return
    }
    val starredKeys = remember(starred) { starred.map { it.key }.toHashSet() }
    LazyColumn(
        Modifier.fillMaxSize().imePadding(),
        state = state,
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        if (query.isBlank()) {
            item { SectionHeader(R.drawable.sym_star_fill, "Starred") }
            items(starred, key = { "star" + it.key }) { m -> MessageHit(m, byThread[m.threadId], "", starred = true) { onOpenMessage(m) } }
            return@LazyColumn
        }
        if (chats.isNotEmpty()) {
            item { SectionHeader(R.drawable.sym_person, "Chats") }
            items(chats, key = { "c" + it.threadId }) { c ->
                ConversationRow(c, true, c.threadId in selected, onClick = { onOpen(c) }, onLongClick = { onLongPress(c) })
            }
        }
        if (found.isNotEmpty()) {
            item { SectionHeader(R.drawable.sym_chat, if (found.size == 1) "1 message" else "${found.size} messages") }
            items(found, key = { "m" + it.key }) { m ->
                MessageHit(m, byThread[m.threadId], query, starred = m.key in starredKeys) { onOpenMessage(m) }
            }
        }
    }
}

@Composable
private fun SectionHeader(icon: Int, title: String) {
    Row(Modifier.padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Sym(icon, null, Modifier.size(18.dp), MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }
}

/** One message found by search (or starred): who, when, and the words around the match. */
@Composable
private fun MessageHit(m: Message, chat: Conversation?, query: String, starred: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val address = chat?.address ?: m.address
    val name = when {
        !m.isIncoming -> "You \u2192 " + (chat?.recipients ?: listOf(m.address)).joinToString(", ") { Contacts.displayName(context, it) }
        else -> Contacts.displayName(context, m.address.ifBlank { address })
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Avatar(address, Contacts.displayName(context, address), chat?.category ?: Category.PERSONAL, size = 44.dp, group = chat?.isGroup == true)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (starred) {
                    Sym(R.drawable.sym_star_fill, "Starred", Modifier.size(16.dp), colors.tertiary)
                    Spacer(Modifier.width(6.dp))
                }
                Text(dayLabel(m.date), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            Text(
                remember(m.body, query, colors) { highlight(excerpt(m.body, query), query, colors.tertiaryContainer, colors.onTertiaryContainer) },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Starts a long message a little before the match, so the match is visible in three lines. */
internal fun excerpt(body: String, query: String): String {
    val flat = body.replace('\n', ' ')
    val at = NumberSearch.matches(flat, query).firstOrNull()?.first ?: -1
    if (at < 60) return flat
    val start = flat.lastIndexOf(' ', at - 40).takeIf { it > 0 } ?: (at - 40)
    return "\u2026" + flat.substring(start).trimStart()
}

private fun highlight(text: String, query: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color) =
    androidx.compose.ui.text.buildAnnotatedString {
        append(text)
        NumberSearch.matches(text, query).forEach {
            addStyle(androidx.compose.ui.text.SpanStyle(background = bg, color = fg, fontWeight = FontWeight.Bold), it.first, it.last + 1)
        }
    }

/** Pinned chats on top; sortedBy is stable, so both groups stay newest first. */
internal fun pinnedFirst(list: List<Conversation>, pinned: Set<Long>?): List<Conversation> =
    if (pinned.isNullOrEmpty()) list else list.sortedByDescending { it.threadId in pinned }

/** Where the inbox was left: tab, search and scroll, so coming back from a chat lands in the same place. */
class InboxPlace {
    var tab: Category = Category.PERSONAL
    /** The search that was open, or null when there wasn't one. */
    var query: String? = null
    /** First visible row and its offset, per tab. */
    val scroll = mutableMapOf<Category, Pair<Int, Int>>()
    /** First visible row and its offset in the search results. */
    var searchScroll: Pair<Int, Int> = 0 to 0
}

/** Press-and-hold has no visible sign, so say once what it does. */
@Composable
private fun LongPressTip(onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.Top) {
            Sym(R.drawable.sym_lightbulb, null, Modifier.padding(top = 2.dp), MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Tip: press and hold a chat to pick it. Then you can pin it, move it to another tab, mark it read or delete it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                androidx.compose.material3.TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Got it") }
            }
        }
    }
}

@Composable
private fun MarkAllReadRow(count: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (count == 1) "1 unread chat" else "$count unread chats",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        androidx.compose.material3.TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) {
            Sym(R.drawable.sym_done_all, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Mark all read")
        }
    }
}

@Composable
private fun SpamBanner(count: Int, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.errorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(MaterialTheme.shapes.medium).clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Sym(R.drawable.sym_report, null, Modifier.size(20.dp), colors.onErrorContainer)
            Spacer(Modifier.width(12.dp))
            Text(
                if (count == 1) "1 new message looks like a scam. Moved to Spam." else "$count new messages look like scams. Moved to Spam.",
                style = MaterialTheme.typography.bodyMedium, color = colors.onErrorContainer, modifier = Modifier.weight(1f),
            )
            Sym(R.drawable.sym_chevron_right, null, Modifier.size(20.dp), colors.onErrorContainer)
        }
    }
}

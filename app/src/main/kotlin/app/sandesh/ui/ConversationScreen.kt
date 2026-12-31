package app.sandesh.ui

import android.content.Intent
import android.net.Uri
import android.provider.Telephony
import android.util.Patterns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import app.sandesh.R
import app.sandesh.core.Category
import app.sandesh.core.FinanceParser
import app.sandesh.core.OtpExtractor
import app.sandesh.core.Sender
import app.sandesh.core.SenderParser
import app.sandesh.data.Contacts
import app.sandesh.data.Message
import app.sandesh.data.splitRecipients
import app.sandesh.data.starKey
import java.util.Calendar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    address: String,
    messages: List<Message>,
    initialText: String,
    onBack: () -> Unit,
    onSend: (text: String, subId: Int?, image: Uri?) -> Unit,
    onDelete: () -> Unit,
    onBlock: () -> Unit,
    /** A business the user blocked: the menu offers "Unblock" instead. */
    isBlocked: Boolean = false,
    onUnblock: () -> Unit = {},
    onDeleteMessages: (List<Message>) -> Unit = {},
    initialSelection: Set<String> = emptySet(),
    /** "Move to spam" in the menu; null hides it. */
    onReportSpam: (() -> Unit)? = null,
    /**
     * The chat is in the Spam folder: the menu offers "Not spam" instead, links can't be tapped and
     * a banner says why. Null (not known yet) offers neither.
     */
    isSpam: Boolean? = false,
    onNotSpam: () -> Unit = {},
    /** Null hides starring (the feature is off). */
    starred: Set<String>? = null,
    onStar: (List<Message>) -> Unit = {},
    /** A message to scroll to and highlight, e.g. one picked from search or Starred. */
    focusKey: String? = null,
    /** Deletes go to Recently deleted, so the dialogs say so. */
    deleteToBin: Boolean = false,
    /** Every change the user makes to the message being written, to keep as the chat's draft. */
    onTextChange: (String) -> Unit = {},
    /** "Send again" under a message that failed; null hides it. */
    onResend: ((Message, subId: Int?) -> Unit)? = null,
    /** Words that couldn't be sent, to put back in the empty box; [onUnsentShown] once they have been seen to. */
    unsent: String? = null,
    onUnsentShown: () -> Unit = {},
) {
    val context = LocalContext.current
    val sims = remember { activeSims(context) }
    var sim by remember { mutableStateOf(sims.firstOrNull { it.subId == app.sandesh.settings.Prefs.get(context).defaultSim } ?: sims.firstOrNull()) }
    var text by rememberSaveable { mutableStateOf(initialText) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    var pendingUrl by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var image by remember { mutableStateOf<Uri?>(null) }
    // Long-press a message to select it; then tap more to add them. Back clears the selection.
    var selected by remember { mutableStateOf(initialSelection) }
    var confirmDeleteSelected by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()
    androidx.activity.compose.BackHandler(enabled = selecting) { selected = emptySet() }
    val recipients = remember(address) { splitRecipients(address) }
    val isGroup = recipients.size > 1
    val sender = remember(address) { SenderParser.parse(address) }
    val isPerson = !isGroup && sender is Sender.Person
    val listState = rememberLazyListState()
    // Businesses' headers (AX-HDFCBK-S) can't receive replies, and RCS business chats need RCS.
    val canReply = isGroup || (sender !is Sender.Business && sender !is Sender.Agent)
    val name = recipients.joinToString(", ") { Contacts.displayName(context, it) }
    val category = remember(address, messages.lastOrNull()?.key) {
        app.sandesh.data.SavedOverrides.get(context).classify(address, messages.lastOrNull()?.body.orEmpty())
    }
    val rows = remember(messages) { chatRows(messages) }

    var focused by remember(focusKey) { mutableStateOf(focusKey) }
    var didInitialScroll by remember { mutableStateOf(false) }
    // The last row index we scrolled for: "near the bottom" means near the end of the list as it
    // was, so a new message keeps you at the bottom but older rows loading in don't strand you.
    var lastIndexSeen by remember { mutableStateOf(-1) }
    // A message sent again moves to the end of the chat: follow it there, from wherever it was.
    // While the failed one is still here nothing was sent (its photo is gone, say), so stay put.
    var followResend by remember { mutableStateOf<String?>(null) }
    val lastKey = rows.lastOrNull()?.key
    LaunchedEffect(lastKey) {
        if (followResend != null && lastKey != null && rows.none { it.key == followResend }) { followResend = null; listState.scrollToItem(rows.lastIndex) }
    }
    LaunchedEffect(unsent) {
        if (unsent == null) return@LaunchedEffect
        if (text.isBlank()) text = unsent
        onUnsentShown()
    }
    LaunchedEffect(rows.size, focusKey) {
        if (rows.isEmpty()) { didInitialScroll = false; lastIndexSeen = -1; return@LaunchedEffect }
        val target = focused?.let { k -> rows.indexOfFirst { it.key == k } }?.takeIf { it >= 0 }
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        val nearBottom = !didInitialScroll || lastVisible >= lastIndexSeen - 3
        lastIndexSeen = rows.lastIndex
        if (target != null) {
            listState.scrollToItem(maxOf(0, target - 1))
            didInitialScroll = true
            kotlinx.coroutines.delay(2500)
            focused = null
        } else if (nearBottom) {
            listState.scrollToItem(rows.lastIndex)
            didInitialScroll = true
        }
    }

    Scaffold(
        topBar = {
            if (selecting) SelectionBar(
                count = selected.size,
                onClose = { selected = emptySet() },
                onCopy = {
                    val copied = messages.filter { it.key in selected }.mapNotNull { it.body.takeIf(String::isNotBlank) }.joinToString("\n\n")
                    if (copied.isNotBlank()) app.sandesh.otp.copySensitive(context, "Messages", copied)
                    selected = emptySet()
                },
                onDelete = { confirmDeleteSelected = true },
                onStar = if (starred == null) null else ({
                    onStar(messages.filter { it.key in selected })
                    selected = emptySet()
                }),
                allStarred = starred != null && messages.filter { it.key in selected }.let { it.isNotEmpty() && it.all { m -> m.starKey in starred } },
            ) else TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(address, name, category, size = 40.dp, group = isGroup)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            val sub = when {
                                isGroup -> "${recipients.size} people"
                                isPerson && name != address -> address
                                !canReply -> "Business · replies not possible"
                                else -> null
                            }
                            if (sub != null) Text(
                                sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Sym(R.drawable.sym_arrow_back, "Back") }
                },
                actions = {
                    if (isPerson) IconButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$address"))) }
                    }) { Sym(R.drawable.sym_call, "Call") }
                    Box {
                        IconButton(onClick = { menu = true }) { Sym(R.drawable.sym_more_vert, "More options") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            // Android's block list holds phone numbers; an RCS brand's id can't go there.
                            if (isBlocked) DropdownMenuItem(
                                text = { Text("Unblock") },
                                leadingIcon = { Sym(R.drawable.sym_block, null) },
                                onClick = { menu = false; onUnblock() },
                            ) else if (!isGroup && sender !is Sender.Agent) DropdownMenuItem(
                                text = { Text("Block") },
                                leadingIcon = { Sym(R.drawable.sym_block, null) },
                                onClick = { menu = false; confirmBlock = true },
                            )
                            if (isGroup || isSpam == null) Unit
                            else if (isSpam) DropdownMenuItem(
                                text = { Text("Not spam") },
                                leadingIcon = { Sym(R.drawable.sym_verified_user, null) },
                                onClick = { menu = false; onNotSpam() },
                            ) else if (onReportSpam != null) DropdownMenuItem(
                                text = { Text("Move to spam") },
                                leadingIcon = { Sym(R.drawable.sym_report, null) },
                                onClick = { menu = false; onReportSpam() },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete conversation") },
                                leadingIcon = { Sym(R.drawable.sym_delete, null) },
                                onClick = { menu = false; confirmDelete = true },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (canReply) Composer(
                text = text,
                onTextChange = { text = it; onTextChange(it) },
                sims = sims,
                sim = sim,
                onSimChange = { sim = it },
                image = image,
                onImageChange = { image = it },
                onSend = {
                    onSend(text.trim(), sim?.subId, image)
                    text = ""
                    image = null
                },
            ) else NoReplyNote()
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (isSpam == true) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Sym(R.drawable.sym_report, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "In Spam · links are off for your safety",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onNotSpam) {
                            Text("Not spam", color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                items(rows, key = { it.key }) { row ->
                    when (row) {
                        is ChatRow.Day -> DayDivider(row.label)
                        is ChatRow.Bubble -> Bubble(
                            row,
                            showSender = isGroup,
                            selected = row.key in selected || row.key == focused,
                            starred = starred?.contains(row.m.starKey) == true,
                            linksEnabled = isSpam == false && !selecting,
                            onOpenLink = { target ->
                                if (target.startsWith("tel:")) {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse(target))) }
                                } else {
                                    pendingUrl = target
                                }
                            },
                            onClick = { if (selecting) selected = selected.toggle(row.key) },
                            onLongClick = { selected = selected.toggle(row.key) },
                            onResend = if (onResend == null || !canReply || selecting) null else ({
                                followResend = row.key
                                onResend(row.m, sim?.subId)
                            }),
                        )
                    }
                }
            }
        }
    }

    pendingUrl?.let { target ->
        val host = remember(target) { runCatching { Uri.parse(target).host?.takeIf { it.isNotBlank() } }.getOrNull() ?: target }
        AlertDialog(
            onDismissRequest = { pendingUrl = null },
            icon = { Sym(R.drawable.sym_link, null) },
            title = { Text("Open link?") },
            text = {
                Text("This will open $host in your browser.\n\n$target\n\nOnly open links from senders you trust.")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingUrl = null
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                        .onFailure {
                            android.widget.Toast.makeText(context, "Couldn't open that link", android.widget.Toast.LENGTH_SHORT).show()
                        }
                }) { Text("Open") }
            },
            dismissButton = { TextButton(onClick = { pendingUrl = null }) { Text("Cancel") } },
        )
    }

    if (confirmBlock) AlertDialog(
        onDismissRequest = { confirmBlock = false },
        icon = { Sym(R.drawable.sym_block, null) },
        title = { Text("Block $name?") },
        text = {
            val bin = if (deleteToBin) " (it waits in Recently deleted for 30 days)" else ""
            Text(
                if (sender is Sender.Business) "Their texts will go to Spam without a sound, whichever ${sender.entity} sender ID they use. " +
                    (if (sender.type == app.sandesh.core.MessageType.GOVERNMENT) "Only government notices, one-time codes and alerts about your account or money will still reach you.\n\n"
                    else "Only one-time codes and alerts about your account or money will still reach you.\n\n") +
                    "This conversation will be deleted$bin. You can unblock them in Settings."
                else "You won't get their messages or calls, and this conversation will be deleted$bin. You can unblock them in Settings.",
            )
        },
        confirmButton = { TextButton(onClick = { confirmBlock = false; onBlock() }) { Text("Block") } },
        dismissButton = { TextButton(onClick = { confirmBlock = false }) { Text("Cancel") } },
    )

    if (confirmDeleteSelected) AlertDialog(
        onDismissRequest = { confirmDeleteSelected = false },
        icon = { Sym(R.drawable.sym_delete, null) },
        title = { Text(if (selected.size == 1) "Delete this message?" else "Delete ${selected.size} messages?") },
        text = { Text(if (deleteToBin) "They'll wait in Recently deleted for 30 days, in case you change your mind." else "They will be removed from this phone.") },
        confirmButton = {
            TextButton(onClick = {
                confirmDeleteSelected = false
                onDeleteMessages(messages.filter { it.key in selected })
                selected = emptySet()
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirmDeleteSelected = false }) { Text("Cancel") } },
    )

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        icon = { Sym(R.drawable.sym_delete, null) },
        title = { Text("Delete this conversation?") },
        text = { Text(if (deleteToBin) "It will wait in Recently deleted for 30 days, in case you change your mind." else "All its messages will be removed from this phone.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

/** What the chat list shows: day dividers, and messages that know their neighbours. */
private sealed interface ChatRow {
    val key: String
    data class Day(val label: String, override val key: String) : ChatRow
    /** [first]/[last]: whether this bubble starts or ends a run from the same side. */
    data class Bubble(val m: Message, val first: Boolean, val last: Boolean) : ChatRow {
        override val key get() = m.key
    }
}

private fun chatRows(messages: List<Message>): List<ChatRow> {
    val out = ArrayList<ChatRow>(messages.size + 16)
    // One calendar for the whole chat: making one per message was most of the cost of opening a long chat.
    val cal = Calendar.getInstance()
    val days = LongArray(messages.size) { dayKey(messages[it].date, cal) }
    var lastDay = -1L
    fun together(a: Int, b: Int): Boolean {
        val x = messages.getOrNull(a) ?: return false
        val y = messages.getOrNull(b) ?: return false
        return x.isIncoming == y.isIncoming && x.address == y.address &&
            days[a] == days[b] && kotlin.math.abs(y.date - x.date) < 10 * 60_000
    }
    messages.forEachIndexed { i, m ->
        val day = days[i]
        if (day != lastDay) {
            out += ChatRow.Day(dayLabel(m.date), "d${day}_$i")
            lastDay = day
        }
        out += ChatRow.Bubble(m, first = !together(i - 1, i), last = !together(i, i + 1))
    }
    return out
}

private fun dayKey(millis: Long, c: Calendar = Calendar.getInstance()): Long {
    c.timeInMillis = millis
    return c.get(Calendar.YEAR) * 1000L + c.get(Calendar.DAY_OF_YEAR)
}

@Composable
private fun DayDivider(label: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

private fun <T> Set<T>.toggle(x: T) = if (x in this) this - x else this + x

/** The top bar while messages or chats are selected: how many, and what you can do with them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionBar(
    count: Int,
    onClose: () -> Unit,
    onDelete: () -> Unit,
    onCopy: (() -> Unit)? = null,
    onMarkRead: (() -> Unit)? = null,
    onMove: (() -> Unit)? = null,
    onStar: (() -> Unit)? = null,
    allStarred: Boolean = false,
    onPin: (() -> Unit)? = null,
    allPinned: Boolean = false,
    onSpam: (() -> Unit)? = null,
) {
    TopAppBar(
        title = {
            // With many actions on a small phone or big text, "2 selected" doesn't fit: show just "2".
            val full = "$count selected"
            val style = androidx.compose.ui.text.TextStyle.Default.merge(MaterialTheme.typography.titleLarge)
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            androidx.compose.foundation.layout.BoxWithConstraints {
                val fits = measurer.measure(full, style, maxLines = 1).size.width <= constraints.maxWidth
                Text(
                    if (fits) full else "$count",
                    maxLines = 1,
                    modifier = androidx.compose.ui.Modifier.semantics { contentDescription = full },
                )
            }
        },
        navigationIcon = { IconButton(onClick = onClose) { Sym(R.drawable.sym_close, "Clear selection") } },
        actions = {
            if (onPin != null) IconButton(onClick = onPin) {
                if (allPinned) Sym(R.drawable.sym_keep_off, "Unpin") else Sym(R.drawable.sym_push_pin, "Pin to top")
            }
            if (onMarkRead != null) IconButton(onClick = onMarkRead) { Sym(R.drawable.sym_mark_chat_read, "Mark as read") }
            if (onStar != null) IconButton(onClick = onStar) {
                if (allStarred) Sym(R.drawable.sym_star_fill, "Remove star") else Sym(R.drawable.sym_star, "Star")
            }
            if (onCopy != null) IconButton(onClick = onCopy) { Sym(R.drawable.sym_content_copy, "Copy text") }
            if (onMove != null) IconButton(onClick = onMove) { Sym(R.drawable.sym_drive_file_move, "Move to category") }
            if (onSpam != null) IconButton(onClick = onSpam) { Sym(R.drawable.sym_report, "Move to spam") }
            IconButton(onClick = onDelete) { Sym(R.drawable.sym_delete, "Delete") }
        },
        colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            titleContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            navigationIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            actionIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    )
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    row: ChatRow.Bubble,
    showSender: Boolean,
    selected: Boolean,
    starred: Boolean = false,
    linksEnabled: Boolean = true,
    onOpenLink: (String) -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onResend: (() -> Unit)? = null,
) {
    val m = row.m
    val context = LocalContext.current
    val mine = !m.isIncoming
    val colors = MaterialTheme.colorScheme
    val failed = m.isFailed
    val big = 20.dp
    val small = 6.dp
    // Joined corners are tight on the sender's side, so a run of messages reads as one block.
    val shape = if (mine) RoundedCornerShape(big, if (row.first) big else small, if (row.last) big else small, big)
    else RoundedCornerShape(if (row.first) big else small, big, big, if (row.last) big else small)
    val bg = when {
        failed -> colors.errorContainer
        mine -> colors.primary
        else -> colors.surfaceContainerHigh
    }
    val fg = when {
        failed -> colors.onErrorContainer
        mine -> colors.onPrimary
        else -> colors.onSurface
    }
    // From a phone number only a service-style code ("OTP", "verification code") gets the
    // Copy chip, as in the inbox: a friend's "gate code is 4582" is just a message.
    // Parsed once per message, not again on every redraw while scrolling.
    val (otp, tx) = remember(m.key, m.body) {
        val sender = if (m.isIncoming) SenderParser.parse(m.address) else null
        val otp = if (sender != null && (sender !is Sender.Person || OtpExtractor.looksLikeOtpFromPerson(m.body))) OtpExtractor.extract(m.body) else null
        val tx = if (sender is Sender.Business || sender is Sender.Agent) FinanceParser.parse(m.address, m.body) else null
        otp to tx
    }
    val bodyText = remember(m.key, m.body, fg, linksEnabled) {
        if (m.body.isBlank()) null else if (linksEnabled) linkify(m.body, fg, onOpenLink) else AnnotatedString(m.body)
    }
    val time = remember(m.date) { android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(m.date)) }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(if (selected) colors.primary.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select message")
            .padding(top = if (row.first) 6.dp else 2.dp),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        if (showSender && m.isIncoming && row.first && m.address.isNotBlank()) {
            Text(
                Contacts.displayName(context, m.address),
                style = MaterialTheme.typography.labelMedium,
                color = colors.primary,
                modifier = Modifier.padding(start = 12.dp, bottom = 2.dp),
            )
        }
        Surface(shape = shape, color = bg, contentColor = fg, modifier = Modifier.widthIn(max = 320.dp)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                m.attachments.forEach { a ->
                    if (a.isImage) AttachmentImage(a.uri)
                    else Text("📎 ${a.contentType}", style = MaterialTheme.typography.bodyMedium)
                }
                if (bodyText != null) Text(bodyText, style = MaterialTheme.typography.bodyLarge, color = fg)
                if (otp != null) {
                    Spacer(Modifier.height(10.dp))
                    OtpWithCopy(otp)
                }
                if (tx != null) {
                    Spacer(Modifier.height(8.dp))
                    AmountChip(tx.amount, tx.direction)
                }
            }
        }
        if (row.last || failed || starred) {
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (starred) {
                    Sym(R.drawable.sym_star_fill, "Starred", Modifier.size(16.dp), colors.tertiary)
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    time,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
                if (mine) {
                    val (icon, label, tint) = status(m)
                    Spacer(Modifier.width(6.dp))
                    Sym(icon, null, Modifier.size(16.dp), tint)
                    Spacer(Modifier.width(4.dp))
                    Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
                }
            }
        }
        // On its own line, so it fits whatever the text size.
        if (failed && onResend != null) TextButton(onClick = onResend) {
            Sym(R.drawable.sym_send, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Send again")
        }
    }
}

@Composable
private fun status(m: Message): Triple<Int, String, androidx.compose.ui.graphics.Color> {
    val c = MaterialTheme.colorScheme
    return when {
        m.type == Telephony.Sms.MESSAGE_TYPE_FAILED -> Triple(R.drawable.sym_error, "Not sent", c.error)
        m.type == Telephony.Sms.MESSAGE_TYPE_OUTBOX || m.type == Telephony.Sms.MESSAGE_TYPE_QUEUED ->
            Triple(R.drawable.sym_schedule, "Sending…", c.onSurfaceVariant)
        m.status == Telephony.Sms.STATUS_COMPLETE -> Triple(R.drawable.sym_done_all, "Delivered", c.primary)
        m.status == Telephony.Sms.STATUS_FAILED -> Triple(R.drawable.sym_error, "Not delivered", c.error)
        else -> Triple(R.drawable.sym_check, "Sent", c.onSurfaceVariant)
    }
}

private val telPattern = Regex("""(?<!\d)((\+91[\s-]?)?[6-9]\d{9}|18[06]0[\s-]?\d{3}[\s-]?\d{4})(?!\d)""")
private val schemePrefix = Regex("""^https?://""", RegexOption.IGNORE_CASE)

/** Web links and phone numbers in a message become tappable (routed through [onOpenLink] for safe confirmation). */
private fun linkify(body: String, color: androidx.compose.ui.graphics.Color, onOpenLink: (String) -> Unit): AnnotatedString {
    val style = TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Medium))
    val spans = buildList {
        Patterns.WEB_URL.matcher(body).let { mt -> while (mt.find()) add(Triple(mt.start(), mt.end(), "url")) }
        telPattern.findAll(body).forEach { add(Triple(it.range.first, it.range.last + 1, "tel")) }
    }.sortedBy { it.first }
    if (spans.isEmpty()) return AnnotatedString(body)
    return buildAnnotatedString {
        var i = 0
        for ((s, e, kind) in spans) {
            if (s < i) continue
            append(body.substring(i, s))
            val text = body.substring(s, e)
            val target = when (kind) {
                "tel" -> "tel:" + text.filter { it.isDigit() || it == '+' }
                // "HTTPS://Bank.in" is a full link too; only bare "bank.in/x" needs a scheme.
                else -> schemePrefix.find(text)
                    ?.let { m -> m.value.lowercase() + text.substring(m.value.length) } ?: "https://$text"
            }
            withLink(LinkAnnotation.Clickable(tag = target, styles = style, linkInteractionListener = { onOpenLink(target) })) {
                append(text)
            }
            i = e
        }
        append(body.substring(i))
    }
}

@Composable
private fun NoReplyNote() {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Text(
            "This is an automated sender. Replies can't be sent to it.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
        )
    }
}

@Composable
fun Composer(
    text: String,
    onTextChange: (String) -> Unit,
    sims: List<Sim>,
    sim: Sim?,
    onSimChange: (Sim) -> Unit,
    image: Uri?,
    onImageChange: (Uri?) -> Unit,
    onSend: () -> Unit,
    sendEnabled: Boolean = true,
) {
    var simMenu by remember { mutableStateOf(false) }
    // The system photo picker: Sandesh only sees the one photo the user picks.
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onImageChange(uri)
    }
    val canSend = sendEnabled && (text.isNotBlank() || image != null)
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.navigationBarsPadding().imePadding().padding(horizontal = 8.dp, vertical = 8.dp)) {
            AnimatedVisibility(image != null) {
                Row(Modifier.padding(start = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    image?.let { uri ->
                        val bmp by rememberImage(uri, maxPx = 200)
                        bmp?.let { Image(it, "Photo to send", Modifier.size(72.dp).clip(MaterialTheme.shapes.medium), contentScale = ContentScale.Crop) }
                    }
                    TextButton(onClick = { onImageChange(null) }) { Text("Remove photo") }
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                        IconButton(onClick = {
                            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }) { Sym(R.drawable.sym_add_photo_alternate, "Attach photo", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Box(Modifier.weight(1f).padding(vertical = 16.dp)) {
                            if (text.isEmpty()) Text(
                                "Text message", style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            BasicTextField(
                                value = text,
                                onValueChange = onTextChange,
                                maxLines = 6,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (sims.size > 1 && sim != null) {
                            Box {
                                TextButton(onClick = { simMenu = true }) {
                                    Sym(R.drawable.sym_sim_card, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("${sims.indexOf(sim) + 1}")
                                }
                                DropdownMenu(expanded = simMenu, onDismissRequest = { simMenu = false }) {
                                    sims.forEach { s ->
                                        DropdownMenuItem(text = { Text(s.label) }, onClick = { onSimChange(s); simMenu = false })
                                    }
                                }
                            }
                        } else Spacer(Modifier.width(8.dp))
                    }
                }
                Spacer(Modifier.width(8.dp))
                val sendBg by animateColorAsState(
                    if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, label = "send",
                )
                FilledIconButton(
                    onClick = onSend,
                    enabled = canSend,
                    modifier = Modifier.size(56.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = sendBg,
                        disabledContainerColor = sendBg,
                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) { Sym(R.drawable.sym_send, "Send") }
            }
        }
    }
}

@Composable
private fun AttachmentImage(uri: Uri) {
    val state by rememberImageState(uri)
    when (val s = state) {
        ImageLoadState.Loading -> Box(Modifier.size(200.dp, 150.dp)) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
        ImageLoadState.Failed -> Row(
            Modifier.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Sym(R.drawable.sym_image, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Couldn't load photo", style = MaterialTheme.typography.bodyMedium)
        }
        is ImageLoadState.Loaded -> Image(
            s.bitmap, "Photo",
            Modifier.padding(bottom = 4.dp).widthIn(max = 260.dp).heightIn(max = 320.dp).clip(RoundedCornerShape(14.dp)),
            contentScale = ContentScale.Fit,
        )
    }
}

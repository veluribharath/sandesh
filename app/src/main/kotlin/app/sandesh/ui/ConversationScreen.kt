package app.sandesh.ui

import android.net.Uri
import android.provider.Telephony
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import app.sandesh.data.splitRecipients
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.sandesh.core.OtpExtractor
import app.sandesh.core.Sender
import app.sandesh.core.SenderParser
import app.sandesh.data.Contacts
import app.sandesh.data.Message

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
) {
    val context = LocalContext.current
    val sims = remember { activeSims(context) }
    var sim by remember { mutableStateOf(sims.firstOrNull { it.subId == app.sandesh.settings.Prefs.get(context).defaultSim } ?: sims.firstOrNull()) }
    var text by rememberSaveable { mutableStateOf(initialText) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    var image by remember { mutableStateOf<Uri?>(null) }
    val recipients = splitRecipients(address)
    val isGroup = recipients.size > 1
    val listState = rememberLazyListState()
    // Businesses' headers (AX-HDFCBK-S) can't receive replies.
    val canReply = isGroup || SenderParser.parse(address) !is Sender.Business

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        recipients.joinToString(", ") { Contacts.displayName(context, it) },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    if (!isGroup) IconButton(onClick = { confirmBlock = true }) { Icon(Icons.Default.Warning, "Block sender") }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete conversation") }
                },
            )
        },
        bottomBar = {
            if (canReply) Composer(
                text = text,
                onTextChange = { text = it },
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
            )
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(messages, key = { it.key }) { Bubble(it, showSender = isGroup) }
        }
    }

    if (confirmBlock) AlertDialog(
        onDismissRequest = { confirmBlock = false },
        title = { Text("Block ${Contacts.displayName(context, address)}?") },
        text = { Text("You won't get their messages or calls, and this conversation will be deleted. You can unblock from the menu on the main screen.") },
        confirmButton = { TextButton(onClick = { confirmBlock = false; onBlock() }) { Text("Block") } },
        dismissButton = { TextButton(onClick = { confirmBlock = false }) { Text("Cancel") } },
    )

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this conversation?") },
        text = { Text("All its messages will be removed from this phone.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Bubble(m: Message, showSender: Boolean) {
    val context = LocalContext.current
    val mine = !m.isIncoming
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (showSender && m.isIncoming && m.address.isNotBlank()) {
                    Text(
                        Contacts.displayName(context, m.address),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                m.attachments.forEach { a ->
                    if (a.isImage) AttachmentImage(a.uri)
                    else Text("📎 ${a.contentType}", style = MaterialTheme.typography.bodyMedium)
                }
                if (m.body.isNotBlank()) Text(m.body, style = MaterialTheme.typography.bodyLarge)
                if (m.isIncoming) OtpExtractor.extract(m.body)?.let { CopyButton(it) }
                Text(
                    DateUtils.getRelativeTimeSpanString(m.date).toString() + statusLabel(m),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (m.type == Telephony.Sms.MESSAGE_TYPE_FAILED || m.status == Telephony.Sms.STATUS_FAILED) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun statusLabel(m: Message): String = when {
    m.isIncoming -> ""
    m.type == Telephony.Sms.MESSAGE_TYPE_FAILED -> " · Not sent"
    m.type == Telephony.Sms.MESSAGE_TYPE_OUTBOX || m.type == Telephony.Sms.MESSAGE_TYPE_QUEUED -> " · Sending…"
    m.status == Telephony.Sms.STATUS_COMPLETE -> " · Delivered ✓✓"
    m.status == Telephony.Sms.STATUS_FAILED -> " · Not delivered"
    else -> " · Sent ✓"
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
) {
    var simMenu by remember { mutableStateOf(false) }
    // The system photo picker: Sandesh only sees the one photo the user picks.
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onImageChange(uri)
    }
    Surface(tonalElevation = 3.dp) {
      Column(Modifier.imePadding()) {
        if (image != null) {
            Row(Modifier.padding(start = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val bmp by rememberImage(image, maxPx = 200)
                bmp?.let { Image(it, "Photo to send", Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop) }
                TextButton(onClick = { onImageChange(null) }) { Text("Remove photo") }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Icon(Icons.Default.AddCircle, "Attach photo") }
            if (sims.size > 1 && sim != null) {
                Box {
                    AssistChip(onClick = { simMenu = true }, label = { Text("SIM ${sims.indexOf(sim) + 1}") })
                    DropdownMenu(expanded = simMenu, onDismissRequest = { simMenu = false }) {
                        sims.forEach { s ->
                            DropdownMenuItem(text = { Text(s.label) }, onClick = { onSimChange(s); simMenu = false })
                        }
                    }
                }
            }
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                placeholder = { Text("Text message") },
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                maxLines = 5,
            )
            IconButton(onClick = onSend, enabled = text.isNotBlank() || image != null) {
                Icon(Icons.AutoMirrored.Filled.Send, "Send")
            }
        }
      }
    }
}

@Composable
private fun AttachmentImage(uri: Uri) {
    val bmp by rememberImage(uri)
    val b = bmp
    if (b == null) {
        Box(Modifier.size(200.dp, 150.dp)) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
    } else {
        Image(
            b, "Photo",
            Modifier.widthIn(max = 260.dp).heightIn(max = 320.dp).clip(RoundedCornerShape(12.dp)).padding(bottom = 4.dp),
            contentScale = ContentScale.Fit,
        )
    }
}

package app.sandesh.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import app.sandesh.core.Sender
import app.sandesh.core.SenderParser
import app.sandesh.data.SmsRepository
import app.sandesh.data.SortedSms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** All messages from one sender, newest first. */
private data class Conversation(val address: String, val messages: List<SortedSms>) {
    val latest get() = messages.first()
}

private fun displayName(address: String): String = when (val s = SenderParser.parse(address)) {
    is Sender.Business -> s.entity
    else -> address
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen() {
    val context = LocalContext.current
    val inbox by produceState<List<SortedSms>?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { SmsRepository(context).loadInbox() }
    }
    var tab by rememberSaveable { mutableStateOf(Category.PERSONAL) }
    var openAddress by rememberSaveable { mutableStateOf<String?>(null) }

    val conversations = remember(inbox, tab) {
        inbox.orEmpty()
            .filter { it.category == tab }
            .groupBy { it.sms.address }
            .map { (addr, msgs) -> Conversation(addr, msgs) }
            .sortedByDescending { it.latest.sms.timestampMillis }
    }
    val counts = remember(inbox) { inbox.orEmpty().groupingBy { it.category }.eachCount() }

    val open = openAddress?.let { a -> conversations.firstOrNull { it.address == a } }
    BackHandler(enabled = open != null) { openAddress = null }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(title = { Text(open?.let { displayName(it.address) } ?: "Sandesh") })
                if (open == null) {
                    ScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 8.dp) {
                        Category.entries.forEach { c ->
                            Tab(
                                selected = tab == c,
                                onClick = { tab = c },
                                text = { Text("${c.label} (${counts[c] ?: 0})") },
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                inbox == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                open != null -> ConversationView(open)
                conversations.isEmpty() -> Text(
                    "Nothing here yet",
                    Modifier.align(Alignment.Center),
                    style = MaterialTheme.typography.bodyLarge,
                )
                else -> LazyColumn {
                    items(conversations, key = { it.address }) { conv ->
                        ConversationRow(conv, showOtp = tab == Category.OTP) { openAddress = conv.address }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationRow(conv: Conversation, showOtp: Boolean, onClick: () -> Unit) {
    val latest = conv.latest.sms
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                displayName(conv.address),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                DateUtils.getRelativeTimeSpanString(latest.timestampMillis).toString(),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        Text(latest.body, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        if (showOtp) OtpChip(latest.body)
    }
}

@Composable
private fun OtpChip(body: String) {
    val code = OtpExtractor.extract(body) ?: return
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
        Text(code, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        TextButton(onClick = {
            context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("OTP", code))
            Toast.makeText(context, "OTP copied", Toast.LENGTH_SHORT).show()
        }) { Text("Copy") }
    }
}

@Composable
private fun ConversationView(conv: Conversation) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        // Oldest at the top, like a chat.
        items(conv.messages.reversed(), key = { it.sms.id }) { item ->
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(item.sms.body, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        DateUtils.getRelativeTimeSpanString(item.sms.timestampMillis).toString(),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (item.category == Category.OTP) OtpChip(item.sms.body)
                }
            }
        }
    }
}

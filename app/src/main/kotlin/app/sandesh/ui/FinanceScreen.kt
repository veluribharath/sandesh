package app.sandesh.ui

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sandesh.core.Direction
import app.sandesh.core.Mode
import app.sandesh.data.FinanceItem
import app.sandesh.data.MessageStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Calendar
import java.util.Locale

private val green = Color(0xFF2E7D32)

/**
 * Money in and out for one month, read from bank and UPI SMS on this phone.
 * Nothing is stored or uploaded: it's recalculated from the messages each time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinanceScreen(
    onOpenThread: (threadId: Long, address: String) -> Unit,
    showBalances: Boolean = true,
    bottomBar: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    var monthOffset by rememberSaveable { mutableIntStateOf(0) } // 0 = this month, -1 = last month...

    val start = Calendar.getInstance().apply {
        set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.MONTH, monthOffset)
    }
    val end = (start.clone() as Calendar).apply { add(Calendar.MONTH, 1) }
    val items by produceState<List<FinanceItem>?>(null, monthOffset) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching { MessageStore(context).transactions(start.timeInMillis, end.timeInMillis) }.getOrDefault(emptyList())
        }
    }

    FinanceContent(
        month = DateFormat.format("MMMM yyyy", start).toString(),
        canGoNext = monthOffset < 0,
        items = items,
        onPrevious = { monthOffset-- },
        onNext = { monthOffset++ },
        onOpenThread = onOpenThread,
        showBalances = showBalances,
        bottomBar = bottomBar,
    )
}

/** The Finance screen itself, without loading: what screenshot tests render. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinanceContent(
    month: String,
    canGoNext: Boolean,
    items: List<FinanceItem>?,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenThread: (threadId: Long, address: String) -> Unit,
    showBalances: Boolean = true,
    bottomBar: @Composable () -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Finance") },
            )
        },
        bottomBar = bottomBar,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPrevious) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
                Text(
                    month,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onNext, enabled = canGoNext) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month")
                }
            }
            val list = items
            when {
                list == null -> Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
                list.isEmpty() -> Box(Modifier.fillMaxSize()) {
                    Text("No bank or UPI messages this month", Modifier.align(Alignment.Center))
                }
                else -> LazyColumn {
                    item { Summary(list) }
                    if (showBalances) item { Balances(list) }
                    items(list, key = { it.date.toString() + it.threadId + it.tx.amount }) { item ->
                        TransactionRow(item) { onOpenThread(item.threadId, item.address) }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun Summary(list: List<FinanceItem>) {
    val spent = list.filter { it.tx.direction == Direction.DEBIT }.sumOf { it.tx.amount }
    val received = list.filter { it.tx.direction == Direction.CREDIT }.sumOf { it.tx.amount }
    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.weight(1f)) {
            Column(Modifier.padding(16.dp)) {
                Text("Spent", style = MaterialTheme.typography.labelLarge)
                Text(spent.inr(), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.error)
            }
        }
        Card(Modifier.weight(1f)) {
            Column(Modifier.padding(16.dp)) {
                Text("Received", style = MaterialTheme.typography.labelLarge)
                Text(received.inr(), style = MaterialTheme.typography.headlineSmall, color = green)
            }
        }
    }
}

/** Latest known balance for each bank account (list is newest first). */
@Composable
private fun Balances(list: List<FinanceItem>) {
    val latest = list.filter { it.tx.balance != null }
        .distinctBy { (it.tx.bank ?: "") + (it.tx.account ?: "") }
    if (latest.isEmpty()) return
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Balances", style = MaterialTheme.typography.labelLarge)
            latest.forEach {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text(
                        listOfNotNull(it.tx.bank, it.tx.account?.let { a -> "••$a" }).joinToString(" "),
                        modifier = Modifier.weight(1f),
                    )
                    Text(it.tx.balance!!.inr(), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun TransactionRow(item: FinanceItem, onClick: () -> Unit) {
    val tx = item.tx
    val debit = tx.direction == Direction.DEBIT
    val transfer = tx.direction == Direction.TRANSFER
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    transfer -> "Card bill payment"
                    else -> tx.counterparty ?: if (debit) "Payment" else "Money received"
                },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(
                    DateFormat.format("d MMM, h:mm a", item.date).toString(),
                    tx.bank,
                    if (transfer) "Transfer" else modeLabel(tx.mode),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            // Bill payments are your own money moving, so no sign and no colour.
            (when { transfer -> ""; debit -> "− "; else -> "+ " }) + tx.amount.inr(),
            style = MaterialTheme.typography.titleMedium,
            color = when {
                transfer -> MaterialTheme.colorScheme.onSurfaceVariant
                debit -> MaterialTheme.colorScheme.error
                else -> green
            },
        )
    }
}

private fun modeLabel(mode: Mode): String? = when (mode) {
    Mode.UPI -> "UPI"
    Mode.CARD -> "Card"
    Mode.ATM -> "ATM"
    Mode.NETBANKING -> "Net banking"
    Mode.OTHER -> null
}

package app.sandesh.ui

import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sandesh.R
import app.sandesh.core.Direction
import app.sandesh.core.Mode
import app.sandesh.core.SenderNames
import app.sandesh.core.SpendCategorizer
import app.sandesh.core.SpendCategory
import app.sandesh.data.FinanceItem
import app.sandesh.data.FinanceCache
import app.sandesh.data.AccountMessage
import app.sandesh.security.BalanceLock
import app.sandesh.security.rememberBalanceGate
import app.sandesh.data.AccountSummary
import app.sandesh.data.summarizeAccounts
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.roundToInt

enum class FinanceView(val label: String) { SPENDING("Spending"), ACCOUNTS("Accounts") }

/**
 * Money in and out for one month, and every account seen in the last year, read from
 * bank and UPI SMS on this phone. Nothing is stored or uploaded: it's recalculated each time.
 */
@Composable
fun FinanceScreen(
    onOpenThread: (threadId: Long, address: String) -> Unit,
    askBeforeShowing: Boolean = true,
    bottomBar: @Composable () -> Unit = {},
    indexRevision: Int = 0,
    initialView: FinanceView = FinanceView.SPENDING,
    initialAccount: String? = null,
    onViewChange: (FinanceView) -> Unit = {},
    onAccountChange: (String?) -> Unit = {},
) {
    val context = LocalContext.current
    var monthOffset by rememberSaveable { mutableIntStateOf(0) } // 0 = this month, -1 = last month...

    val (start, end) = remember(monthOffset) { FinanceCache.monthRange(monthOffset) }
    // Kept in memory until the messages change, so coming back to Finance is instant. A new
    // [indexRevision] (a bank SMS just arrived) reads again, from memory if nothing changed.
    val shownMonth = remember { intArrayOf(monthOffset) }
    val items by produceState(FinanceCache.peekTransactions(start.timeInMillis, end.timeInMillis), monthOffset, indexRevision) {
        val month = monthOffset
        // Another month starts from "loading"; a new SMS keeps this month on screen while it re-reads.
        value = FinanceCache.peekTransactions(start.timeInMillis, end.timeInMillis) ?: value?.takeIf { shownMonth[0] == month }
        value = withContext(Dispatchers.IO) {
            runCatching { FinanceCache.transactions(context, start.timeInMillis, end.timeInMillis) }.getOrDefault(emptyList())
        }
        shownMonth[0] = month
    }
    val gate = rememberBalanceGate()
    val accounts by produceState(FinanceCache.peekAccounts(), indexRevision) {
        value = withContext(Dispatchers.IO) {
            runCatching { FinanceCache.accounts(context) }.getOrDefault(emptyList())
        }
    }

    FinanceContent(
        month = DateFormat.format("MMMM yyyy", start).toString(),
        canGoNext = monthOffset < 0,
        items = items,
        onPrevious = { monthOffset-- },
        onNext = { monthOffset++ },
        onOpenThread = onOpenThread,
        showBalances = !askBeforeShowing || BalanceLock.unlocked,
        onShowBalances = { show ->
            when {
                !show -> BalanceLock.lock()
                askBeforeShowing -> gate { BalanceLock.unlock() }
                else -> BalanceLock.unlock()
            }
        },
        bottomBar = bottomBar,
        accounts = accounts,
        accountMessages = { account ->
            produceState<List<AccountMessage>?>(null, account.key, indexRevision) {
                value = withContext(Dispatchers.IO) {
                    runCatching { FinanceCache.accountMessages(context, account) }.getOrDefault(emptyList())
                }
            }.value
        },
        initialView = initialView,
        initialAccount = initialAccount,
        onViewChange = onViewChange,
        onAccountChange = onAccountChange,
    )
}

/** Category colours: a fixed, colour-blind-checked order, so a category keeps its colour every month. */
private val lightSeries = listOf(0xFF257DE0, 0xFFF47230, 0xFF00B894, 0xFFF2A600, 0xFFEE7FAC, 0xFF008A17, 0xFF6A4CE2, 0xFF8A8A8A)
private val darkSeries = listOf(0xFF338CED, 0xFFE76624, 0xFF00A888, 0xFFD28E05, 0xFFE24D8B, 0xFF0AAC23, 0xFF9887EF, 0xFF8F8F8F)

@Composable
private fun SpendCategory.color(): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return Color((if (dark) darkSeries else lightSeries)[ordinal])
}

@DrawableRes
private fun SpendCategory.icon(): Int = when (this) {
    SpendCategory.FOOD -> R.drawable.sym_restaurant
    SpendCategory.SHOPPING -> R.drawable.sym_shopping_bag
    SpendCategory.BILLS -> R.drawable.sym_receipt_long
    SpendCategory.HEALTH -> R.drawable.sym_medication
    SpendCategory.TRAVEL -> R.drawable.sym_directions_car
    SpendCategory.CASH -> R.drawable.sym_local_atm
    SpendCategory.PEOPLE -> R.drawable.sym_group
    SpendCategory.OTHER -> R.drawable.sym_payments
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
    showBalances: Boolean = false,
    onShowBalances: (Boolean) -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    accounts: List<AccountSummary>? = emptyList(),
    /** The account's SMS, newest first; null while loading. */
    accountMessages: @Composable (AccountSummary) -> List<AccountMessage>? = { emptyList() },
    initialView: FinanceView = FinanceView.SPENDING,
    initialAccount: String? = null,
    onViewChange: (FinanceView) -> Unit = {},
    onAccountChange: (String?) -> Unit = {},
) {
    var view by rememberSaveable { mutableStateOf(initialView) }
    var openKey by rememberSaveable { mutableStateOf(initialAccount) }
    // Balances stay hidden until unlocked, so the screen can be shown to others.
    val reveal = showBalances

    val open = accounts?.firstOrNull { it.key == openKey }
    if (open != null) {
        androidx.activity.compose.BackHandler { openKey = null; onAccountChange(null) }
        AccountDetail(open, accountMessages(open), reveal, { onShowBalances(!reveal) }, { openKey = null; onAccountChange(null) }, onOpenThread)
        return
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Finance") }) },
        bottomBar = bottomBar,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                FinanceView.entries.forEachIndexed { i, v ->
                    SegmentedButton(
                        selected = view == v,
                        onClick = { view = v; onViewChange(v) },
                        shape = SegmentedButtonDefaults.itemShape(i, FinanceView.entries.size),
                        modifier = Modifier.heightIn(min = 48.dp),
                        icon = {},
                        label = { Text(v.label) },
                    )
                }
            }
            when (view) {
                FinanceView.SPENDING -> Spending(month, canGoNext, items, onPrevious, onNext, onOpenThread)
                FinanceView.ACCOUNTS -> AccountsList(accounts, reveal, onShowBalances) { openKey = it.key; onAccountChange(it.key) }
            }
        }
    }
}

@Composable
private fun Spending(
    month: String,
    canGoNext: Boolean,
    items: List<FinanceItem>?,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenThread: (threadId: Long, address: String) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        MonthPicker(month, canGoNext, onPrevious, onNext)
        val list = items
        when {
            list == null -> Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
            list.isEmpty() -> EmptyState(
                R.drawable.sym_account_balance_wallet,
                "No bank messages this month",
                "When your bank sends an SMS about a payment or a credit, it's added up here. Nothing leaves your phone.",
            )
            else -> {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item { Summary(list) }
                    item { WhereItWent(list) }
                    transactionsByDay(list, onOpenThread)
                }
            }
        }
    }
}

internal fun androidx.compose.foundation.lazy.LazyListScope.transactionsByDay(
    list: List<FinanceItem>,
    onOpenThread: (threadId: Long, address: String) -> Unit,
) {
    list.groupBy { dayLabel(it.date) }.forEach { (day, dayItems) ->
        item(key = "h$day") {
            Text(
                day,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp, top = 8.dp),
            )
        }
        item(key = "d$day") {
            Card {
                dayItems.forEach { item ->
                    TransactionRow(item) { onOpenThread(item.threadId, item.address) }
                }
            }
        }
    }
}

@Composable
internal fun Card(content: @Composable () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column { content() }
    }
}

@Composable
private fun MonthPicker(month: String, canGoNext: Boolean, onPrevious: () -> Unit, onNext: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) { Sym(R.drawable.sym_chevron_left, "Previous month") }
        Text(
            month,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        IconButton(onClick = onNext, enabled = canGoNext, modifier = Modifier.size(48.dp)) {
            Sym(R.drawable.sym_chevron_right, "Next month")
        }
    }
}

@Composable
private fun Summary(list: List<FinanceItem>) {
    val extra = LocalSandeshColors.current
    val spent = list.filter { it.tx.direction == Direction.DEBIT }.sumOf { it.tx.amount }
    val received = list.filter { it.tx.direction == Direction.CREDIT }.sumOf { it.tx.amount }
    val bills = list.filter { it.tx.direction == Direction.TRANSFER }.sumOf { it.tx.amount }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Text("Spent", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(
                spent.inrRounded(),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Pill(R.drawable.sym_arrow_downward, "Received", received.inrRounded(), extra.moneyIn, Modifier.weight(1f))
                if (bills > 0) Pill(R.drawable.sym_credit_card, "Card bills", bills.inrRounded(), MaterialTheme.colorScheme.onSurfaceVariant, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Pill(@DrawableRes icon: Int, label: String, value: String, iconTint: Color, modifier: Modifier = Modifier) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = modifier) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Sym(icon, null, Modifier.size(20.dp), iconTint)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** Spending split by category: one thin bar of the whole, then each part named with its amount and share. */
@Composable
private fun WhereItWent(list: List<FinanceItem>) {
    val parts = remember(list) {
        list.filter { it.tx.direction == Direction.DEBIT }
            .groupBy { SpendCategorizer.categorize(it.tx) }
            .mapValues { (_, v) -> v.sumOf { it.tx.amount } }
            .toList()
            .sortedWith(compareBy<Pair<SpendCategory, Double>> { it.first == SpendCategory.OTHER }.thenByDescending { it.second })
    }
    val total = parts.sumOf { it.second }
    if (total <= 0) return
    Card {
        Column(Modifier.padding(20.dp)) {
            Text("Where it went", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            // The segmented bar: widths proportional to spend, 2dp surface gaps between parts.
            Row(
                Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).clearAndSetSemantics { },
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                parts.forEach { (c, amount) ->
                    Box(Modifier.weight((amount / total).toFloat().coerceAtLeast(0.01f)).fillMaxSize().background(c.color()))
                }
            }
            Spacer(Modifier.height(12.dp))
            parts.forEach { (c, amount) ->
                val pct = (amount * 100 / total).roundToInt()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics(mergeDescendants = true) {
                        contentDescription = "${c.label}, ${amount.inrRounded()}, $pct percent"
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CategoryIcon(c)
                    Spacer(Modifier.width(12.dp))
                    Text(c.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(
                        "$pct%",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(amount.inrRounded(), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
internal fun CategoryIcon(c: SpendCategory, size: androidx.compose.ui.unit.Dp = 36.dp) {
    val color = c.color()
    Box(
        Modifier.size(size).clip(CircleShape).background(color.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        Sym(c.icon(), null, Modifier.size(size * 0.55f), color)
    }
}

@Composable
internal fun TransactionRow(item: FinanceItem, onClick: () -> Unit) {
    val context = LocalContext.current
    val extra = LocalSandeshColors.current
    val tx = item.tx
    val debit = tx.direction == Direction.DEBIT
    val transfer = tx.direction == Direction.TRANSFER
    val category = SpendCategorizer.categorize(tx)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            debit -> CategoryIcon(category, 44.dp)
            else -> Box(
                Modifier.size(44.dp).clip(CircleShape)
                    .background((if (transfer) MaterialTheme.colorScheme.onSurfaceVariant else extra.moneyIn).copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Sym(
                    if (transfer) R.drawable.sym_swap_horiz else R.drawable.sym_arrow_downward, null, Modifier.size(24.dp),
                    if (transfer) MaterialTheme.colorScheme.onSurfaceVariant else extra.moneyIn,
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    transfer -> "Card bill payment"
                    tx.counterparty != null -> SpendCategorizer.displayName(tx.counterparty!!)
                    tx.mode == Mode.ATM -> "Cash withdrawal"
                    debit -> "Payment"
                    else -> "Money received"
                },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(
                    tx.bank?.let(SenderNames::friendly),
                    modeLabel(tx.mode)?.takeIf { m -> !transfer && tx.bank?.let(SenderNames::friendly)?.contains(m) != true },
                    DateFormat.getTimeFormat(context).format(java.util.Date(item.date)),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            // Bill payments are your own money moving, so no sign and no colour.
            (when { transfer -> ""; debit -> "− "; else -> "+ " }) + tx.amount.inr(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = when {
                transfer -> MaterialTheme.colorScheme.onSurfaceVariant
                debit -> MaterialTheme.colorScheme.onSurface
                else -> extra.moneyIn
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

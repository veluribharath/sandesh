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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sandesh.R
import app.sandesh.core.AccountKind
import app.sandesh.data.AccountSummary
import app.sandesh.core.Direction
import app.sandesh.core.SpendCategorizer
import app.sandesh.data.AccountMessage

private const val HIDDEN = "• • • • •"
private const val RECENT_MS = 2 * 86_400_000L

private val AccountKind.title get() = when (this) {
    AccountKind.BANK -> "Bank accounts"
    AccountKind.CARD -> "Credit cards"
    AccountKind.WALLET -> "Wallets"
}

@get:DrawableRes
private val AccountKind.icon get() = when (this) {
    AccountKind.BANK -> R.drawable.sym_account_balance
    AccountKind.CARD -> R.drawable.sym_credit_card
    AccountKind.WALLET -> R.drawable.sym_account_balance_wallet
}

private val AccountSummary.title get() = name + (last4?.let { "  ••$it" } ?: "")

private fun date(millis: Long) = DateFormat.format("d MMM yyyy", millis).toString()

/** The main figure for an account and what it means. */
private data class Figure(val label: String, val amount: Double?, val asOf: Long?)

private fun AccountSummary.figure(): Figure = when (kind) {
    AccountKind.CARD -> when {
        totalDue != null -> Figure("Total due", totalDue, null)
        availableLimit != null -> Figure("Limit left", availableLimit, limitDate)
        else -> Figure("Limit left", null, null)
    }
    else -> Figure("Balance", balance, balanceDate)
}

private fun AccountSummary.subtitle(): String {
    val f = figure()
    return when {
        kind == AccountKind.CARD && totalDue != null -> "Total due" + (dueDate?.let { " by $it" } ?: "")
        f.amount != null && f.asOf != null -> "${f.label} on ${date(f.asOf)}"
        else -> "Last SMS on ${date(lastSeen)}"
    }
}

/** Every bank account, credit card and wallet seen in SMS during the last year. */
@Composable
fun AccountsList(
    accounts: List<AccountSummary>?,
    reveal: Boolean,
    onReveal: (Boolean) -> Unit,
    onOpen: (AccountSummary) -> Unit,
) {
    when {
        accounts == null -> Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
        accounts.isEmpty() -> EmptyState(
            R.drawable.sym_account_balance,
            "No accounts yet",
            "Bank accounts, cards and wallets appear here once their SMS arrive, with the last balance they mention.",
        )
        else -> LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { RevealCard(reveal, onReveal) }
            AccountKind.entries.forEach { kind ->
                val list = accounts.filter { it.kind == kind }
                if (list.isNotEmpty()) {
                    item(key = "h$kind") {
                        Row(Modifier.padding(start = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Sym(kind.icon, null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text(kind.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    item(key = "l$kind") {
                        Card {
                            list.forEachIndexed { i, a ->
                                if (i > 0) HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.outlineVariant)
                                AccountRow(a, reveal) { onOpen(a) }
                            }
                        }
                    }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.Top) {
                    Sym(R.drawable.sym_shield_lock, null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Worked out on this phone from your SMS. Nothing is uploaded.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun RevealCard(reveal: Boolean, onReveal: (Boolean) -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(
            Modifier
                .fillMaxWidth()
                .toggleable(reveal, role = Role.Switch, onValueChange = onReveal)
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Sym(if (reveal) R.drawable.sym_lock_open else R.drawable.sym_lock, null, Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
                Text("Show balances", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Switch(checked = reveal, onCheckedChange = null)
            }
            Text(
                (if (reveal) "Hidden again when you leave Sandesh or after 5 minutes. " else "Unlock with your fingerprint, face or phone PIN. ") +
                    "Balances come from your bank's SMS, so they may differ from your bank's records. " +
                    "A dot marks accounts updated in the last 2 days.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun AccountRow(a: AccountSummary, reveal: Boolean, onClick: () -> Unit) {
    val recent = System.currentTimeMillis() - a.lastSeen < RECENT_MS
    val f = a.figure()
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            IconCircle(a.kind.icon)
            if (recent) Box(
                Modifier.align(Alignment.TopEnd).size(12.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainer).padding(2.dp)
                    .clip(CircleShape).background(MaterialTheme.colorScheme.primary)
                    .semantics { contentDescription = "Updated recently" },
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(a.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                a.subtitle(), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (f.amount != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                if (reveal) f.amount.inr() else HIDDEN,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { if (!reveal) contentDescription = "Balance hidden" },
            )
        }
        Sym(R.drawable.sym_chevron_right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun IconCircle(@DrawableRes icon: Int, size: androidx.compose.ui.unit.Dp = 44.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Sym(icon, null, Modifier.size(size * 0.5f), MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

/** One account: its latest figure, then its transactions from the last year. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountDetail(
    account: AccountSummary,
    messages: List<AccountMessage>?,
    reveal: Boolean,
    onToggleReveal: () -> Unit,
    onBack: () -> Unit,
    onOpenThread: (threadId: Long, address: String) -> Unit,
    initiallyExpanded: Long? = null,
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val f = account.figure()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(account.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Sym(R.drawable.sym_arrow_back, "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(f.label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.weight(1f))
                            if (f.amount != null) androidx.compose.material3.TextButton(
                                onClick = onToggleReveal,
                                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                            ) {
                                Text(if (reveal) "Hide" else "Show")
                            }
                        }
                        Text(
                            when {
                                f.amount == null -> "Not in SMS yet"
                                reveal -> f.amount.inr()
                                else -> HIDDEN
                            },
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = if (f.amount != null && !reveal) Modifier.semantics { contentDescription = "Balance hidden" } else Modifier,
                        )
                        val note = when {
                            account.kind == AccountKind.CARD && account.totalDue != null && account.dueDate != null -> "Pay by ${account.dueDate}"
                            f.asOf != null -> "As of ${date(f.asOf)}, from SMS. May differ from your bank's records."
                            else -> "Last SMS on ${date(account.lastSeen)}"
                        }
                        Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        if (account.kind == AccountKind.CARD && account.totalDue != null && account.availableLimit != null) {
                            Text(
                                "Available limit " + if (reveal) account.availableLimit.inr() else HIDDEN,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = if (!reveal) Modifier.semantics { contentDescription = "Available limit hidden" } else Modifier,
                            )
                        }
                    }
                }
            }
            when {
                messages == null -> item { Box(Modifier.fillMaxWidth().padding(32.dp)) { CircularProgressIndicator(Modifier.align(Alignment.Center)) } }
                messages.isEmpty() -> item {
                    Text(
                        "No messages about this account in the last year.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                else -> {
                    item {
                        Text(
                            "${messages.size} ${if (messages.size == 1) "message" else "messages"} in the last year. Tap one to read it in full.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 8.dp, top = 4.dp),
                        )
                    }
                    messages.groupBy { dayLabel(it.message.date) }.forEach { (day, dayItems) ->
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
                                dayItems.forEachIndexed { i, m ->
                                    if (i > 0) HorizontalDivider(Modifier.padding(start = 76.dp), color = MaterialTheme.colorScheme.surface)
                                    AccountMessageRow(
                                        m, reveal, expanded == m.message.id,
                                        onToggle = { expanded = if (expanded == m.message.id) null else m.message.id },
                                        onOpenThread = { onOpenThread(m.message.threadId, m.message.address) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Hides the balance figures inside an SMS preview while balances are hidden. */
private val balanceFigure = Regex(
    """((?:avl\.?\s*bal(?:ance)?|available\s+(?:bal(?:ance)?|limit)|avbl\.?\s*bal|\bbal(?:ance)?|limit|outstanding|due)\s*(?:is|:|-|of)?\s*(?:rs\.?|inr|₹)?\s*)\d[\d,]*(?:\.\d{1,2})?""",
    RegexOption.IGNORE_CASE,
)
private val balanceWord = Regex("""\b(?:bal(?:ance)?|limit|outstanding|due)\b""", RegexOption.IGNORE_CASE)
private val rupees = Regex("""((?:rs\.?|inr|₹)\s*)\d[\d,]*(?:\.\d{1,2})?""", RegexOption.IGNORE_CASE)
// After a balance word, figures written like money even without "Rs": "is 21,070.55", "is 4500.00", "is 4500".
// Dates (01-12-26) and account endings (XX1234) don't look like this, so they stay.
private val bareAmount = Regex("""(?<![\w/.-])(?:\d{1,3}(?:,\d{2,3})+(?:\.\d{1,2})?|\d+\.\d{1,2}|(?<=(?:is|of|:|-)\s)\d{3,})(?![\d/-])""", RegexOption.IGNORE_CASE)

/** Masks every rupee figure from the first balance word on, so "Bal in A/c XX1234 is INR 21,070" hides too. */
internal fun maskBalances(body: String): String {
    val masked = body.replace(balanceFigure) { it.groupValues[1] + "••••" }
    val at = balanceWord.find(masked)?.range?.first ?: return masked
    return masked.substring(0, at) + masked.substring(at)
        .replace(rupees) { it.groupValues[1] + "••••" }
        .replace(bareAmount, "••••")
}

@Composable
private fun AccountMessageRow(
    m: AccountMessage,
    reveal: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenThread: () -> Unit,
) {
    val extra = LocalSandeshColors.current
    val tx = m.tx
    val debit = tx?.direction == Direction.DEBIT
    val transfer = tx?.direction == Direction.TRANSFER
    Column(
        Modifier.fillMaxWidth().clickable(onClickLabel = if (expanded) "Show less" else "Read message", onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when {
                tx == null -> IconCircle(R.drawable.sym_sms)
                debit -> CategoryIcon(SpendCategorizer.categorize(tx), 44.dp)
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
                        tx == null -> updateTitle(m.message.body)
                        transfer -> "Card bill payment"
                        tx.counterparty != null -> SpendCategorizer.displayName(tx.counterparty!!)
                        tx.mode == app.sandesh.core.Mode.ATM -> "Cash withdrawal"
                        debit -> "Payment"
                        else -> "Money received"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    shortTime(m.message.date),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (tx != null) {
                Spacer(Modifier.width(8.dp))
                Text(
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
        Text(
            // Balance figures stay masked until unlocked, even in a message opened in full.
            if (reveal) m.message.body else maskBalances(m.message.body),
            style = if (expanded) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
            color = if (expanded) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 60.dp, top = 6.dp),
        )
        if (expanded) {
            Row(Modifier.padding(start = 52.dp, top = 4.dp)) {
                CopyButton(if (reveal) m.message.body else maskBalances(m.message.body), label = "SMS")
                Spacer(Modifier.width(8.dp))
                androidx.compose.material3.TextButton(onClick = onOpenThread) { Text("Open conversation") }
            }
        }
    }
}

private fun updateTitle(body: String): String {
    val b = body.lowercase()
    return when {
        "statement" in b || "total due" in b || "amt due" in b || "min due" in b || "minimum due" in b -> "Statement"
        "limit" in b -> "Limit update"
        "bal" in b -> "Balance update"
        else -> "Account message"
    }
}

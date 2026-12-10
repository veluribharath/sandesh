package app.sandesh.data

import app.sandesh.core.entity
import app.sandesh.core.AccountKind
import app.sandesh.core.AccountUpdate
import app.sandesh.core.Sender
import app.sandesh.core.SenderNames
import app.sandesh.core.SenderParser
import app.sandesh.core.Transaction

/** One bank account, credit card or wallet, as last described by its SMS. */
data class AccountSummary(
    val key: String,
    val kind: AccountKind,
    val issuer: String,          // sender entity, e.g. "HDFCBK"
    val last4: String?,
    val lastSeen: Long,          // when an SMS last mentioned it
    val balance: Double?,
    val balanceDate: Long?,
    val availableLimit: Double?,
    val limitDate: Long?,
    val totalDue: Double?,
    val dueDate: String?,
) {
    val name: String get() = AccountUpdate.issuerFamily(issuer).ifEmpty { SenderNames.friendly(issuer) }
}

/** An SMS that mentions an account, with when it arrived. */
data class AccountEvent(val update: AccountUpdate, val date: Long)

/** Folds account SMS (any order) into one summary per account, newest facts first. */
fun summarizeAccounts(events: List<AccountEvent>): List<AccountSummary> =
    events.sortedByDescending { it.date }.groupBy { it.update.key }.map { (key, list) ->
        val latest = list.first()
        val bal = list.firstOrNull { it.update.balance != null }
        val lim = list.firstOrNull { it.update.availableLimit != null }
        val due = list.firstOrNull { it.update.totalDue != null }
        AccountSummary(
            key = key,
            kind = latest.update.kind,
            issuer = latest.update.issuer,
            last4 = latest.update.last4,
            lastSeen = latest.date,
            balance = bal?.update?.balance,
            balanceDate = bal?.date,
            availableLimit = lim?.update?.availableLimit,
            limitDate = lim?.date,
            totalDue = due?.update?.totalDue,
            dueDate = due?.update?.dueDate,
        )
    }.sortedWith(compareBy<AccountSummary> { it.kind }.thenByDescending { it.lastSeen })

/** Whether a transaction belongs to [account]: same bank family and, where known, the same last digits. */
fun FinanceItem.belongsTo(account: AccountSummary): Boolean {
    val bank = tx.bank ?: return false
    if (AccountUpdate.issuerFamily(bank) != account.name) return false
    return account.last4 == null || tx.account?.takeLast(4) == account.last4
}

/** One SMS about an account: its full text, plus the money it moved when the SMS says. */
data class AccountMessage(val message: Message, val tx: Transaction?)

/**
 * Whether an SMS is about this account. The sender must be the same bank or wallet, and the
 * last digits must match: the ones parsed from the SMS when there are any, otherwise the
 * digits appearing anywhere in its text. Accounts with no known digits (most wallets) take
 * the issuer's SMS that name no other account.
 */
fun AccountSummary.owns(address: String, body: String, update: AccountUpdate?, tx: Transaction?): Boolean {
    val entity = tx?.bank ?: update?.issuer ?: SenderParser.parse(address).entity ?: return false
    if (AccountUpdate.issuerFamily(entity) != name) return false
    val parsed = update?.last4
    val spent = tx?.account?.takeLast(4)
    return if (last4 != null) {
        when {
            // The account parser also names the account's kind, so a card never passes for a bank account.
            parsed == last4 -> update!!.kind == kind
            // A bill payment names the debited bank account (tx) and the card it paid (update): both count.
            spent == last4 -> parsed != spent
            parsed == null && spent == null -> Regex("""(?<!\d)$last4(?!\d)""").containsMatchIn(body)
            else -> false
        }
    } else {
        parsed == null && spent == null && (update == null || update.kind == kind)
    }
}

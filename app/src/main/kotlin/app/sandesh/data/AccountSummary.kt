package app.sandesh.data

import app.sandesh.core.AccountKind
import app.sandesh.core.AccountUpdate
import app.sandesh.core.SenderNames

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

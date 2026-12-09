package app.sandesh.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A credit card bill from its statement SMS: how much, by when, and whether a payment came in since. */
data class Bill(
    val accountKey: String,
    val name: String,          // "HDFC Bank"
    val last4: String?,
    val amount: Double,
    val dueDate: LocalDate,
    val statementAt: Long,     // when the statement SMS arrived
    val paidAt: Long? = null,  // a card payment seen after the statement
    val threadId: Long = -1,   // where the statement SMS is, to open it
    val messageId: Long = -1,
) {
    val paid: Boolean get() = paidAt != null
    fun daysLeft(today: LocalDate): Long = ChronoUnit.DAYS.between(today, dueDate)
}

object Bills {
    /** A statement SMS, as the account parser read it. */
    data class Statement(val update: AccountUpdate, val receivedAt: Long, val receivedOn: LocalDate, val threadId: Long = -1, val messageId: Long = -1)
    /** A card bill payment (a TRANSFER) and when it arrived. */
    data class Payment(val tx: Transaction, val receivedAt: Long, val body: String = "")

    /**
     * The newest bill of each card that has an amount due and a pay-by date, marked paid when a
     * payment for that card (same issuer, and same last digits where both are known) came after it.
     */
    fun from(statements: List<Statement>, payments: List<Payment>): List<Bill> {
        return statements
            .filter { it.update.kind == AccountKind.CARD && (it.update.totalDue ?: 0.0) > 0.0 && it.update.dueDate != null }
            .sortedByDescending { it.receivedAt }
            .distinctBy { it.update.key }
            .mapNotNull { s ->
                val due = SmsDates.parse(s.update.dueDate!!, s.receivedOn) ?: return@mapNotNull null
                val family = AccountUpdate.issuerFamily(s.update.issuer)
                val card = s.update.last4
                val cardMentioned = card?.let { Regex("""(?<!(?:rs\.?|inr|₹)\s{0,3})(?<!\d)${Regex.escape(it)}(?!\d)""", RegexOption.IGNORE_CASE) }
                val paid = payments.filter { p ->
                    val digits = p.tx.account?.takeLast(4)
                    val sameIssuer = p.tx.bank?.let { AccountUpdate.issuerFamily(it) == family } == true
                    val issuerCompatible = p.tx.bank == null || sameIssuer
                    p.receivedAt > s.receivedAt && p.tx.direction == Direction.TRANSFER && when {
                        // Require issuer compatibility so cards from different banks with the same last 4 don't cross-match.
                        digits != null && card != null && digits == card && issuerCompatible -> true
                        // Same issuer: the parsed digits may be the bank account the money came from
                        // ("A/c XX5678 towards your Credit Card XX1234"), so look for the card's digits in the body.
                        sameIssuer -> card == null || digits == null || cardMentioned!!.containsMatchIn(p.body)
                        else -> false
                    }
                }.minOfOrNull { it.receivedAt }
                Bill(s.update.key, family.ifEmpty { s.update.issuer }, s.update.last4, s.update.totalDue!!, due, s.receivedAt, paid, s.threadId, s.messageId)
            }
            .sortedBy { it.dueDate }
    }

    /** Which reminder, if any, is due today for [bill]: [daysBefore] ahead, then on the day itself. */
    fun reminderToday(bill: Bill, today: LocalDate, daysBefore: Int): Reminder? {
        if (bill.paid || daysBefore <= 0) return null
        val left = bill.daysLeft(today)
        return when {
            left == 0L -> Reminder.DUE_TODAY
            left in 1..daysBefore.toLong() -> Reminder.SOON
            else -> null
        }
    }

    enum class Reminder { SOON, DUE_TODAY }
}

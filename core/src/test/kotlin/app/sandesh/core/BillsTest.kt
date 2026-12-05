package app.sandesh.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BillsTest {
    private val dec4 = LocalDate.of(2026, 12, 4)

    @Test fun readsCommonDateShapes() {
        val want = LocalDate.of(2026, 12, 15)
        listOf("15-12-26", "15/12/2026", "15 Dec 2026", "15-Dec-26", "15th December, 2026", "15Dec26", "15 Dec", "2026-12-15", "15.12.2026")
            .forEach { assertEquals(want, SmsDates.parse(it, dec4), it) }
    }

    @Test fun aYearlessDateJustPastNewYearRollsOver() {
        assertEquals(LocalDate.of(2027, 1, 5), SmsDates.parse("5 Jan", dec4))
        // A date a few days ago stays in this year.
        assertEquals(LocalDate.of(2026, 11, 30), SmsDates.parse("30 Nov", dec4))
    }

    @Test fun ignoresNumbersThatAreNotDates() {
        assertNull(SmsDates.parse("Rs 1234 debited", dec4))
        assertNull(SmsDates.parse("seat 12 34", dec4))
        assertNull(SmsDates.parse("got 2 marks, take 1 junction", dec4))
        assertEquals(LocalDate.of(2026, 9, 5), SmsDates.parse("5 Sept 2026", dec4))
    }

    @Test fun relativeWords() {
        assertEquals(dec4, SmsDates.relative("today", dec4))
        assertEquals(dec4.plusDays(1), SmsDates.relative("Tomorrow", dec4))
        assertEquals(LocalDate.of(2026, 12, 7), SmsDates.relative("Monday", dec4)) // 4 Dec 2026 is a Friday
    }

    @Test fun payByIsADueDate() {
        val a = AccountParser.parse("VM-HDFCBK-S", "HDFC Bank Credit Card XX1234 statement: Total Amt Due Rs 12,345.00, Min Amt Due Rs 620.00. Pay by 15/12/2026.")!!
        assertEquals("15/12/2026", a.dueDate)
        val b = AccountParser.parse("AX-ICICIB-S", "ICICI Bank Credit Card XX9876: Total amount due INR 4,200 is payable by 20th Dec. Ignore if paid.")!!
        assertEquals("20th Dec", b.dueDate)
    }

    private fun statement(body: String, at: Long, on: LocalDate = dec4, sender: String = "AD-SBICRD-S") =
        Bills.Statement(AccountParser.parse(sender, body)!!, at, on)

    @Test fun billIsPaidOnlyByALaterPaymentForThatCard() {
        val s = statement("Statement for SBI Card ending 5519: Total Amount Due Rs 12,450.00, Min Due Rs 620. Due date 15-12-26.", at = 100)
        val unpaid = Bills.from(listOf(s), emptyList()).single()
        assertEquals(LocalDate.of(2026, 12, 15), unpaid.dueDate)
        assertEquals(12450.0, unpaid.amount)
        assertTrue(!unpaid.paid)

        val otherCard = FinanceParser.parse("AD-SBICRD-S", "Payment of Rs 5,000 received towards your SBI Credit Card ending 1111. Thank you.")!!
        val thisCard = FinanceParser.parse("AD-SBICRD-S", "Payment of Rs 12,450 received towards your SBI Credit Card ending 5519. Thank you.")!!
        assertEquals(Direction.TRANSFER, thisCard.direction)
        assertTrue(!Bills.from(listOf(s), listOf(Bills.Payment(otherCard, 200))).single().paid)
        assertTrue(!Bills.from(listOf(s), listOf(Bills.Payment(thisCard, 50))).single().paid) // before the statement
        assertEquals(200L, Bills.from(listOf(s), listOf(Bills.Payment(thisCard, 200))).single().paidAt)
    }

    @Test fun aSameBankPaymentFromASavingsAccountCounts() {
        val s = statement("HDFC Bank Credit Card XX1234 statement: Total Amt Due Rs 12,345.00. Pay by 15/12/2026.", at = 100, sender = "VM-HDFCBK-S")
        val fromSavings = FinanceParser.parse("VM-HDFCBK-S", "Rs 12,345 debited from A/c XX5678 towards your HDFC Bank Credit Card XX1234 on 10-12-26.")!!
        assertEquals(Direction.TRANSFER, fromSavings.direction)
        assertEquals(200L, Bills.from(listOf(s), listOf(Bills.Payment(fromSavings, 200, "Rs 12,345 debited from A/c XX5678 towards your HDFC Bank Credit Card XX1234 on 10-12-26."))).single().paidAt)
    }

    @Test fun aBillKnowsWhereItsStatementIs() {
        val u = AccountParser.parse("AD-SBICRD-S", "Statement for SBI Card ending 5519: Total Amount Due Rs 12,450.00. Due date 15-12-26.")!!
        val bill = Bills.from(listOf(Bills.Statement(u, 100, dec4, threadId = 7, messageId = 42)), emptyList()).single()
        assertEquals(7L, bill.threadId)
        assertEquals(42L, bill.messageId)
    }

    @Test fun onlyTheNewestStatementPerCardCounts() {
        val old = statement("Statement for SBI Card ending 5519: Total Amount Due Rs 9,000. Due date 15-11-26.", at = 1, on = LocalDate.of(2026, 11, 1))
        val new = statement("Statement for SBI Card ending 5519: Total Amount Due Rs 12,450. Due date 15-12-26.", at = 2)
        assertEquals(12450.0, Bills.from(listOf(old, new), emptyList()).single().amount)
    }

    @Test fun remindersComeAheadAndOnTheDay() {
        val bill = Bill("k", "SBI", "5519", 100.0, LocalDate.of(2026, 12, 15), 0)
        assertNull(Bills.reminderToday(bill, LocalDate.of(2026, 12, 11), 3))
        assertEquals(Bills.Reminder.SOON, Bills.reminderToday(bill, LocalDate.of(2026, 12, 12), 3))
        assertEquals(Bills.Reminder.SOON, Bills.reminderToday(bill, LocalDate.of(2026, 12, 14), 3))
        assertEquals(Bills.Reminder.DUE_TODAY, Bills.reminderToday(bill, LocalDate.of(2026, 12, 15), 3))
        assertNull(Bills.reminderToday(bill, LocalDate.of(2026, 12, 16), 3))
        assertNull(Bills.reminderToday(bill.copy(paidAt = 5), LocalDate.of(2026, 12, 14), 3))
        assertNull(Bills.reminderToday(bill, LocalDate.of(2026, 12, 14), 0)) // reminders off
    }
}

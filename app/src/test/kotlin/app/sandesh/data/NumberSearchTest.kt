package app.sandesh.data

import android.content.ContentValues
import android.provider.Telephony
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Searching for amounts, however the search or the message groups the digits. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NumberSearchTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val store by lazy { MessageStore(context) }
    private var next = 0L

    @Before fun setUp() {
        SandeshIndex.resetForTests()
        Robolectric.setupContentProvider(FakeSmsProvider::class.java, "sms")
    }

    private fun sms(body: String, address: String = "AD-HDFCBK-S"): String {
        next++
        context.contentResolver.insert(Telephony.Sms.CONTENT_URI, ContentValues().apply {
            put(Telephony.Sms.THREAD_ID, next)
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, 1_700_000_000_000L + next)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
            put(Telephony.Sms.READ, 1)
        })
        return body
    }

    private fun find(query: String, limit: Int = 300) = store.searchMessages(query, limit).map { it.body }.toSet()

    @Test fun findsAnAmountWithOrWithoutCommas() {
        val hits = setOf(
            sms("Rs 45000 credited to A/c XX1234"),
            sms("Rs.45,000.00 debited from A/c XX1234"),
            sms("INR45,000 spent on card XX9876"),
            sms("Paid \u20B945,000, thank you"),
            sms("Rs45000 received"),
        )
        sms("Rs 1,45,000 credited")
        sms("Rs 45,000,000 is not the same")
        sms("Meet at 45, 000 is no amount")
        assertEquals(hits, find("45000"))
        assertEquals(hits, find("45,000"))
        assertEquals(hits, find(" 45,000 "))
        assertEquals("a comma still being typed", hits, find("45,000,"))
    }

    @Test fun findsLakhsInIndianOrWesternGrouping() {
        val hits = setOf(
            sms("Rs 1,45,000 credited"),
            sms("Total 145,000 due"),
            sms("Sent 145000 by NEFT"),
        )
        val crore = sms("Sum assured Rs.1,00,00,000/-")
        sms("Rs 45,000 credited")
        listOf("145000", "1,45,000", "145,000").forEach { assertEquals(it, hits, find(it)) }
        assertEquals(setOf(crore), find("10000000"))
        assertEquals(setOf(crore), find("10,000,000"))
    }

    @Test fun findsAnAmountTogetherWithWordsAndSymbols() {
        val debit = sms("Rs.45,000.00 debited from A/c XX1234")
        val credit = sms("Rs.45,000.00 credited to A/c XX1234")
        val rupee = sms("Paid \u20B945,000 for rent")
        assertEquals(setOf(debit), find("45000 debited"))
        assertEquals(setOf(debit, credit), find("Rs 45000"))
        assertEquals(setOf(debit, credit), find("rs45000"))
        assertEquals(setOf(debit, credit), find("Rs.45000"))
        assertEquals(setOf(debit, credit), find("45000.00"))
        assertEquals(setOf(rupee), find("\u20B945000"))
    }

    @Test fun plainNumbersStillMatchAsTheyAreTyped() {
        val id = sms("Order 4500012345 shipped")
        val whole = sms("Pay 45000 now")
        val comma = sms("Pay 45,000 now")
        val code = sms("Your OTP is 045000")
        assertEquals(setOf(id, whole), find("450"))
        assertEquals(setOf(id, whole, comma), find("45000"))
        assertEquals("a number typed with commas is complete", setOf(whole, comma), find("45,000"))
        assertEquals("half-typed", setOf(comma), find("45,00"))
        assertEquals(setOf(code), find("045000"))
    }

    @Test fun nearMissesDoNotUseUpTheLimit() {
        val wanted = sms("Rs 45,000 credited")
        repeat(20) { sms("Rs 1,45,000 credited, part $it") }
        assertEquals(setOf(wanted), find("45000", limit = 5))
    }

    @Test fun symbolsWithAnAmountDoNotFindLargerAmounts() {
        val debit = sms("Rs.45,000.00 debited")
        val rupee = sms("Paid \u20B945,000 for rent")
        repeat(5) { sms("Rs.1,45,000.00 debited, part $it"); sms("Paid \u20B945,000,000 for property, part $it") }
        listOf("45000.00", "45,000.00", "Rs.45000", "Rs.45,000").forEach { assertEquals(it, setOf(debit), find(it, limit = 3)) }
        listOf("\u20B945000", "\u20B945,000").forEach { assertEquals(it, setOf(rupee), find(it, limit = 3)) }
    }

    @Test fun looksPastTheFirstPageOfNearMisses() {
        val wanted = sms("Rs 45,000 and Rs 10,000 credited")
        repeat(800) { sms("Rs 1,45,000 and Rs 1,10,000 credited, part $it") }
        for (q in listOf("45000", "45000 10000", "Rs.45000", "Rs 45000")) {
            assertEquals(q, if (q == "Rs.45000") emptySet<String>() else setOf(wanted), find(q))
        }
        var asked = 0
        assertTrue(store.searchMessages("45000", cancelled = { asked++ >= 1 }).isEmpty())
        assertEquals("stops between pages", 2, asked)
    }

    @Test fun amountSearchKeepsTheIndexAsItIs() {
        sms("Rs 45,000 credited")
        find("45000")
        val before = SandeshIndex.get(context).fullRebuilds
        assertTrue(find("45,000").isNotEmpty())
        assertEquals(before, SandeshIndex.get(context).fullRebuilds)
    }
}

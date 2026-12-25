package app.sandesh.core

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The US edition's rules: test-vectors/sorting-us.tsv, plus the details a table can't show. */
class UsSortingTest {
    @BeforeTest fun us() { Region.current = Region.US }
    @AfterTest fun india() { Region.current = Region.INDIA }

    private val rows = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "test-vectors/sorting-us.tsv") }.first { it.exists() }
        .readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }

    @Test fun everyUsCaseSortsAsListed() {
        assertTrue(rows.size > 70)
        val wrong = rows.mapNotNull { row ->
            assertEquals(4, row.size, row.joinToString(" | "))
            val (sender, body, category, spam) = row
            val got = Classifier.classify(sender, body)
            val flagged = SpamDetector.check(sender, body)
            if (category != "-" && got.name != category) "$got, not $category: $sender $body"
            else if (spam != "-" && (flagged != null) != (spam == "yes")) "spam=$flagged, not $spam: $sender $body"
            else null
        }
        assertEquals(emptyList(), wrong, wrong.joinToString("\n"))
    }

    @Test fun readsTheCodeItself() {
        assertEquals("482913", OtpExtractor.extract("G-482913 is your Google verification code."))
        assertEquals("482913", OtpExtractor.extract("Your code:482913"))
        assertEquals("482913", OtpExtractor.extract("482-913 is your code. Questions? Call 800-935-9935"))
        assertEquals("48291357", OtpExtractor.extract("Chase: your one-time code is 48291357 for card ending in 1234"))
        assertEquals("482913", OtpExtractor.extract("Use code 482913 to approve your $1500.00 transfer"))
        assertNull(OtpExtractor.extract("Never share your code. Call 800-935-9935"))
        assertNull(OtpExtractor.extract("Use promo code 2026 at the store"))
    }

    @Test fun scamReasonsSayWhatIsWrong() {
        assertEquals("Fake unpaid toll notice", SpamDetector.check("+12065550147", "Unpaid toll of $4.15. Avoid late fees: https://toll-bill.example.com")?.reason)
        assertEquals("Link pretends to be USPS", SpamDetector.check("+12065550147", "Hello see https://usps-info.net")?.reason)
    }

    @Test fun realSitesAreNotLookalikes() {
        listOf("https://tools.usps.com/go", "https://www.chase.com/x", "dmv.ny.gov/pay", "https://chase-dental.com", "https://pineapple-pay.com", "https://purchase.example.com/account").forEach {
            assertNull(SpamDetector.check("+12065550147", "See $it"), it)
        }
    }

    @Test fun shortCodesHaveNames() {
        assertEquals("Chase", UsShortCodes.nameOf("24273"))
        assertNull(UsShortCodes.nameOf("22395")) // shared by many companies
    }

    @Test fun financeIsOff() {
        assertNull(FinanceParser.parse("HDFCBK", "Rs 500 debited from a/c XX1234"))
        assertNull(AccountParser.parse("HDFCBK", "Rs 500 debited from a/c XX1234. Avl bal Rs 900"))
    }

    @Test fun userChoiceStillWinsAndKeepsCodes() {
        val moved = CategoryOverrides().apply { move(listOf("56457" to Category.PROMOTIONS), Category.PERSONAL) }
        assertEquals(Category.PERSONAL, moved.classify("56457", "30% off ends tonight! Reply STOP to opt out"))
        assertEquals(Category.OTP, moved.classify("56457", "Your code is 482913"))
    }

    @Test fun indiaIsUntouched() {
        Region.current = Region.INDIA
        assertEquals("OTPs", Category.OTP.label)
        assertNotNull(FinanceParser.parse("AX-HDFCBK-S", "Rs 500 debited from a/c XX1234 to VPA shop@upi"))
    }
}

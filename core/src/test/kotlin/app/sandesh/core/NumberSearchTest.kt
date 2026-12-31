package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NumberSearchTest {
    private fun found(text: String, query: String) = NumberSearch.matches(text, query).map { text.substring(it) }

    @Test fun writesAnAmountInEveryGrouping() {
        assertEquals(listOf("1,45,000", "145,000"), NumberSearch.split("145000").first.single().grouped)
        assertEquals(listOf("45,000"), NumberSearch.split("45,000").first.single().grouped)
        assertEquals(listOf("\u20B9145000", "\u20B91,45,000", "\u20B9145,000"), NumberSearch.spellings("\u20B9145000"))
    }

    @Test fun leavesOtherNumbersAlone() {
        // Too short, half-typed, badly grouped, zero-led codes, phone numbers, order codes.
        for (q in listOf("450", "45,00", "1,45", "1,2345,000", "045000", "9811111111", "+919811111111", "AB45000", "45000X")) {
            assertEquals(emptyList(), NumberSearch.split(q).first, q)
            assertEquals(listOf(q), NumberSearch.spellings(q), q)
        }
    }

    @Test fun highlightsTheAmountAsTheMessageWritesIt() {
        assertEquals(listOf("45,000"), found("Rs.45,000.00 debited; balance 1,45,000", "45000"))
        assertEquals(listOf("45000"), found("Rs45000 received", "45,000"))
        assertEquals(listOf("45,000 debited"), found("Rs 45,000 debited", "45000 debited"))
        assertEquals(listOf("45,000"), found("Debited by Rs 45,000", "45000 debited"))
        assertEquals(listOf("Lunch", "lunch"), found("Lunch or no lunch", "lunch"))
        assertEquals(emptyList(), found("Lunch", " "))
    }

    @Test fun matchesPhoneNumbersWithOrWithoutTheCountryCode() {
        for (q in listOf("9811111111", "+919811111111", "919811111111", "09811111111", "98111 11111", "+91 98111-11111", "98111", "0981")) {
            assertTrue(NumberSearch.isPhone(q, "+919811111111"), q)
            assertTrue(NumberSearch.isPhone(q, "98111 11111"), q)
        }
        assertTrue(NumberSearch.isPhone("(415) 555-0132", "+14155550132"))
        assertTrue(NumberSearch.isPhone("111111", "+919811111111"))
    }

    @Test fun aNumberStaysFoundWhileItsCountryCodeIsTyped() {
        val whole = "+91 98111 11111"
        for (n in 6..whole.length) assertTrue(NumberSearch.isPhone(whole.take(n), "+919811111111"), whole.take(n))
        for (q in listOf("0091 98111 1111", "919811111", "+91-98111-1111")) assertTrue(NumberSearch.isPhone(q, "+919811111111"), q)
        for (saved in listOf("98111 11111", "09811111111")) assertTrue(NumberSearch.isPhone("+91 98111 1111", saved), saved)
        assertTrue(NumberSearch.isPhone("+44 7911 12345", "+447911123456"))
        for (q in listOf("+91", "9198", "91981", "+91 98112 1111", "+91 98111 111112")) {
            assertFalse(NumberSearch.isPhone(q, "+919811111111"), q)
        }
    }

    @Test fun findsANumberByItsLastDigits() {
        for (address in listOf("+919811143210", "98111 43210")) {
            for (q in listOf("3210", "43210", "432 10")) assertTrue(NumberSearch.isPhone(q, address), q)
            for (q in listOf("210", "4321", "1432")) assertFalse(NumberSearch.isPhone(q, address), q)
        }
    }

    @Test fun findsNumbersCopiedFromOtherApps() {
        for (q in listOf("+91\u00A098111\u00A011111", "+91 98111\u201111111", "\u202A+91 98111 11111\u202C", "98111\u201311111")) {
            assertTrue(NumberSearch.isPhone(q, "+919811111111"), q)
        }
        assertFalse(NumberSearch.isPhone("98111.11", "+919811111111"))
    }

    @Test fun largerAmountsAreNeitherFoundNorHighlighted() {
        assertEquals(emptyList(), found("Avl bal Rs.1,45,000.00", "45000"))
        assertEquals(listOf("45,000.00"), found("Rs.1,45,000.00; Rs.45,000.00", "45000.00"))
        val twice = "Rs 1,45,000 debited yesterday; Rs 45,000 debited today"
        assertEquals(listOf(twice.lastIndexOf("45,000")), NumberSearch.matches(twice, "45000 debited").map { it.first })
        assertEquals(listOf("45,000"), found("Paid Rs 45,000", "45000 45000"))
        assertFalse(NumberSearch.hasAsTyped("Paid \u20B945,000,000", "\u20B945000"))
        assertFalse(NumberSearch.hasAsTyped("Rs 145000.00", "45000.00"))
        assertTrue(NumberSearch.hasAsTyped("Paid \u20B945,000, thanks", "\u20B945000"))
        assertTrue(NumberSearch.hasAsTyped("Paid Rs45,000.00", "45000.00"))
        // Typed with commas, the amount is complete; without, more digits may follow.
        assertFalse(NumberSearch.hasAsTyped("Paid \u20B9450000", "\u20B945,000"))
        assertTrue(NumberSearch.hasAsTyped("Paid \u20B9450000", "\u20B945000"))
        assertEquals(listOf("paid 45,000"), found("paid 450000; paid 45,000", "paid 45,000"))
    }

    @Test fun aCommaAfterAnAmountIsNotPartOfIt() {
        assertEquals("45000", NumberSearch.split("45,000,").first.single().digits)
        assertEquals(listOf("45000", "10000"), NumberSearch.split("45,000, 10000").first.map { it.digits })
    }

    @Test fun namesShownAsNumbersFollowThePhoneRule() {
        assertFalse(NumberSearch.inName("81111", "+919811111111"))
        assertFalse(NumberSearch.inName("81111", "Amma, +919811111111"))
        assertTrue(NumberSearch.inName("amma", "Amma, +919811111111"))
        assertTrue(NumberSearch.inName("24", "Flat 24"))
        assertTrue(NumberSearch.inName("Amma, Appa", "Amma, Appa"))
    }

    @Test fun otherSearchesDoNotBringUpPeople() {
        for (q in listOf("81111", "111", "45000", "45,000", "98", "", "+", "Amma", "9811111112", "+919811111112")) {
            assertFalse(NumberSearch.isPhone(q, "+919811111111"), q)
        }
        assertFalse(NumberSearch.isPhone("9811111111", "AX-HDFCBK-S"))
    }
}

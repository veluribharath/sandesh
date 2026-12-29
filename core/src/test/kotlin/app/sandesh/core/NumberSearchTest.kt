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

    @Test fun otherSearchesDoNotBringUpPeople() {
        for (q in listOf("11111", "45000", "45,000", "98", "", "+", "Amma", "9811111112", "+919811111112")) {
            assertFalse(NumberSearch.isPhone(q, "+919811111111"), q)
        }
        assertFalse(NumberSearch.isPhone("9811111111", "AX-HDFCBK-S"))
    }
}

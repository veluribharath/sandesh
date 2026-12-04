package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals

class SpendCategorizerTest {
    private fun tx(who: String?, mode: Mode = Mode.UPI) = Transaction(100.0, Direction.DEBIT, null, who, null, mode, "HDFCBK")

    @Test fun merchants() {
        assertEquals(SpendCategory.FOOD, SpendCategorizer.categorize(tx("swiggy@icici")))
        assertEquals(SpendCategory.SHOPPING, SpendCategorizer.categorize(tx("AMAZON", Mode.CARD)))
        assertEquals(SpendCategory.HEALTH, SpendCategorizer.categorize(tx("APOLLO PHARMACY", Mode.CARD)))
        assertEquals(SpendCategory.BILLS, SpendCategorizer.categorize(tx("jio@sbi")))
        assertEquals(SpendCategory.TRAVEL, SpendCategorizer.categorize(tx("IRCTC", Mode.NETBANKING)))
    }

    @Test fun cashAndPeople() {
        assertEquals(SpendCategory.CASH, SpendCategorizer.categorize(tx(null, Mode.ATM)))
        assertEquals(SpendCategory.PEOPLE, SpendCategorizer.categorize(tx("rahul@okaxis")))
        assertEquals(SpendCategory.PEOPLE, SpendCategorizer.categorize(tx("9876543210@ybl")))
        assertEquals(SpendCategory.OTHER, SpendCategorizer.categorize(tx(null, Mode.OTHER)))
    }

    @Test fun names() {
        assertEquals("Apollo Pharmacy", SpendCategorizer.displayName("APOLLO PHARMACY"))
        assertEquals("Swiggy", SpendCategorizer.displayName("swiggy@icici"))
        assertEquals("rahul@okaxis", SpendCategorizer.displayName("rahul@okaxis"))
        assertEquals("NEFT", SpendCategorizer.displayName("NEFT"))
    }
}

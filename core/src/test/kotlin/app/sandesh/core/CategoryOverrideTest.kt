package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class SenderKeyTest {
    @Test fun sameBankThroughDifferentHeaders() {
        assertEquals(SenderKey.of("AX-HDFCBK-S"), SenderKey.of("VM-HDFCBK-T"))
        assertEquals(SenderKey.of("AX-HDFCBK-S"), SenderKey.of("JD-HDFCBK"))
        assertEquals(SenderKey.of("AX-HDFCBK-S"), SenderKey.of("HDFCBK"))
    }

    @Test fun differentBanksDiffer() = assertNotEquals(SenderKey.of("AX-HDFCBK-S"), SenderKey.of("AX-ICICIB-S"))

    @Test fun phoneNumberFormats() {
        assertEquals(SenderKey.of("+91 98765 43210"), SenderKey.of("9876543210"))
        assertEquals(SenderKey.of("+919876543210"), SenderKey.of("098765-43210"))
    }

    @Test fun groupIgnoresOrder() =
        assertEquals(SenderKey.of("+919876543210, +919812345678"), SenderKey.of("9812345678, 9876543210"))

    @Test fun groupIsNotOneOfItsMembers() =
        assertNotEquals(SenderKey.of("+919876543210, +919812345678"), SenderKey.of("+919876543210"))
}

class CategoryOverrideTest {
    @Test fun roundTrip() {
        Category.entries.forEach { c ->
            listOf(true, false).forEach { keep ->
                val o = CategoryOverride(c, keep)
                assertEquals(o, CategoryOverride.decode(o.encode()))
            }
        }
    }

    /** What phones already have saved: a new tab name must not lose anyone's moves. */
    @Test fun movesSavedBeforeARenameStillLoad() {
        assertEquals("TRANSACTIONS", CategoryOverride(Category.TRANSACTIONS).encode())
        assertEquals(CategoryOverride(Category.TRANSACTIONS, keepOtps = false), CategoryOverride.decode("TRANSACTIONS;nootp"))
    }

    @Test fun everyTabIsNamedInOneSentence() =
        assertEquals("Personal, ${Category.TRANSACTIONS.label}, OTPs and Deals", Category.allLabels)

    @Test fun badValuesAreIgnored() {
        assertNull(CategoryOverride.decode(null))
        assertNull(CategoryOverride.decode(""))
        assertNull(CategoryOverride.decode("SPAM"))
    }

    @Test fun movingOutOfOtpsStopsCodeDetection() {
        assertEquals(false, CategoryOverride.moving(Category.OTP, Category.PERSONAL).keepOtps)
        assertEquals(true, CategoryOverride.moving(Category.PROMOTIONS, Category.TRANSACTIONS).keepOtps)
    }
}

class ClassifierOverrideTest {
    private val otp = "551234 is the OTP for your transaction. Do not share."
    private val preApproved = "Your pre-approved credit card limit is ready, apply now"

    @Test fun noOverrideUsesRules() =
        assertEquals(Category.PROMOTIONS, Classifier.classify("VM-HDFCBK", preApproved, null))

    @Test fun overrideBeatsRules() =
        assertEquals(
            Category.TRANSACTIONS,
            Classifier.classify("VM-HDFCBK", preApproved, CategoryOverride(Category.TRANSACTIONS)),
        )

    @Test fun codesStillGoToOtps() =
        assertEquals(Category.OTP, Classifier.classify("VM-HDFCBK", otp, CategoryOverride(Category.TRANSACTIONS)))

    @Test fun unlessMovedOutOfOtps() =
        assertEquals(
            Category.PERSONAL,
            Classifier.classify("+919876543210", "Code word for the gate is 4821", CategoryOverride(Category.PERSONAL, keepOtps = false)),
        )
}

class CategoryOverridesTest {
    @Test fun moveCoversFutureMessagesFromSameSender() {
        val o = CategoryOverrides()
        o.move(listOf("VM-HDFCBK" to Category.PROMOTIONS), Category.TRANSACTIONS)
        // A later message from the same bank, through another header.
        assertEquals(Category.TRANSACTIONS, o.classify("AX-HDFCBK-S", "Get 10% cashback this weekend, shop now"))
        // Other senders are untouched.
        assertEquals(Category.PROMOTIONS, o.classify("VK-MYNTRA-P", "Big sale! Flat 50% off"))
    }

    @Test fun undoRestoresEarlierChoices() {
        val o = CategoryOverrides()
        o.move(listOf("VM-HDFCBK" to Category.PROMOTIONS), Category.TRANSACTIONS)
        val before = o.move(
            listOf("AX-HDFCBK-S" to Category.TRANSACTIONS, "+919876543210" to Category.PERSONAL),
            Category.PROMOTIONS,
        )
        assertEquals(2, o.size)
        o.restore(before)
        assertEquals(CategoryOverride(Category.TRANSACTIONS), o.forAddress("VM-HDFCBK"))
        assertNull(o.forAddress("+919876543210"))
        assertEquals(1, o.size)
    }

    @Test fun resetGoesBackToRules() {
        val o = CategoryOverrides()
        o.move(listOf("VM-HDFCBK" to Category.PROMOTIONS), Category.TRANSACTIONS)
        val before = o.move(listOf("VM-HDFCBK" to Category.TRANSACTIONS), null)
        assertNull(o.forAddress("VM-HDFCBK"))
        assertEquals(Category.PROMOTIONS, o.classify("VM-HDFCBK", "Your pre-approved loan is ready, apply now"))
        o.restore(before)
        assertEquals(Category.TRANSACTIONS, o.forAddress("VM-HDFCBK")?.category)
    }

    @Test fun sameSenderSelectedTwiceKeepsFirstUndoValue() {
        val o = CategoryOverrides()
        val before = o.move(listOf("AX-HDFCBK-S" to Category.PROMOTIONS, "VM-HDFCBK-T" to Category.TRANSACTIONS), Category.PERSONAL)
        assertEquals(1, before.size)
        o.restore(before)
        assertEquals(0, o.size)
    }
}

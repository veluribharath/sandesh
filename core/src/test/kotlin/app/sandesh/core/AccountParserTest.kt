package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AccountParserTest {
    @Test fun bankWithBalance() {
        val a = AccountParser.parse("AX-HDFCBK-S", "Rs.2,450.00 debited from A/c XX1234 to VPA swiggy@icici on 04-12-26. Avl Bal Rs 18,320.55")!!
        assertEquals(AccountKind.BANK, a.kind)
        assertEquals("1234", a.last4)
        assertEquals(18320.55, a.balance)
    }

    @Test fun balanceOnlyAlert() {
        val a = AccountParser.parse("VM-SBIINB-S", "Your A/c XXXXXX1670 has Avl Bal of INR 52,300.00 as on 13-11-26.")!!
        assertEquals("1670", a.last4)
        assertEquals(52300.0, a.balance)
    }

    @Test fun creditCard() {
        val a = AccountParser.parse("JD-AXISBK-S", "Spent INR 5,999 on AXIS Bank Credit Card XX4752 at AMAZON on 03-12-26. Avl Limit INR 94,001")!!
        assertEquals(AccountKind.CARD, a.kind)
        assertEquals("4752", a.last4)
        assertEquals(94001.0, a.availableLimit)
    }

    @Test fun cardStatement() {
        val a = AccountParser.parse("AD-SBICRD-S", "Statement for SBI Card ending 5519: Total Amount Due Rs 12,450.00, Min Due Rs 620. Due date 15-12-26.")!!
        assertEquals(AccountKind.CARD, a.kind)
        assertEquals("5519", a.last4)
        assertEquals(12450.0, a.totalDue)
        assertEquals("15-12-26", a.dueDate)
    }

    @Test fun telecomPlanBalancesAreNotWallets() {
        assertNull(AccountParser.parse("VM-AIRTEL-S", "Your data bal is 1.5 GB, valid till 10-12-26. Recharge now."))
        assertNull(AccountParser.parse("VM-AIRTEL-S", "Talktime balance 25. Validity 28 days."))
        val money = AccountParser.parse("VM-AIRTEL-S", "Rs 500 added to your Airtel Payments Bank wallet. Wallet balance Rs 650.00")
        assertEquals(650.0, money?.balance)
    }

    @Test fun wallet() {
        val a = AccountParser.parse("VK-PHONPE-S", "Rs 200 added to your PhonePe wallet. Wallet balance Rs 450.50")!!
        assertEquals(AccountKind.WALLET, a.kind)
        assertEquals(450.5, a.balance)
    }

    @Test fun skips() {
        assertNull(AccountParser.parse("+919876543210", "A/c 1234 bal 500"))
        assertNull(AccountParser.parse("AD-HDFCBK-S", "123456 is your OTP for A/c XX1234. Do not share."))
        assertNull(AccountParser.parse("AD-HDFCBK-S", "Rs 500 spent on HDFC Bank Debit Card XX9876 at DMART"))
    }
}

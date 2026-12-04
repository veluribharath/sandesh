package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FinanceParserTest {
    private fun parse(from: String, body: String) = FinanceParser.parse(from, body)

    @Test fun upiDebitWithBalance() {
        val t = assertNotNull(parse("AD-HDFCBK-S", "Rs.499.00 debited from A/c XX1234 on 03-12-26 to VPA swiggy@icici. UPI Ref 433211. Avl Bal Rs 12,000.50"))
        assertEquals(499.0, t.amount)
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals("1234", t.account)
        assertEquals("swiggy@icici", t.counterparty)
        assertEquals(12000.50, t.balance)
        assertEquals(Mode.UPI, t.mode)
        assertEquals("HDFCBK", t.bank)
    }

    @Test fun salaryCredit() {
        val t = assertNotNull(parse("VM-SBIINB-S", "Your A/c X5678 is credited with INR 45,000.00 on 01-12-26 by NEFT from ACME PVT LTD. Avl Bal INR 52,310.00"))
        assertEquals(45000.0, t.amount)
        assertEquals(Direction.CREDIT, t.direction)
        assertEquals("5678", t.account)
        assertEquals(52310.0, t.balance)
        assertEquals(Mode.NETBANKING, t.mode)
    }

    @Test fun cardSpendAtMerchant() {
        val t = assertNotNull(parse("JM-ICICIT-T", "INR 1,250.00 spent on ICICI Bank Card XX9012 on 02-Dec-26 at AMAZON PAY INDIA. Avl Lmt: INR 48,750.00"))
        assertEquals(1250.0, t.amount)
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals("9012", t.account)
        assertEquals("AMAZON PAY INDIA", t.counterparty)
        assertEquals(Mode.CARD, t.mode)
    }

    @Test fun debitedThenCreditedToPayeeIsDebit() {
        val t = assertNotNull(parse("AX-KOTAKB-S", "Sent Rs.200.00 from Kotak Bank AC X3344 to ramesh@okaxis on 04-12-26. UPI Ref 1234. Not you? Call 18602662666"))
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals("ramesh@okaxis", t.counterparty)
    }

    @Test fun atmWithdrawal() {
        val t = assertNotNull(parse("VK-AXISBK-S", "Rs 2000 withdrawn at ATM from A/c no. XX7788 on 04-12-26. Bal: Rs 8,450"))
        assertEquals(2000.0, t.amount)
        assertEquals(Mode.ATM, t.mode)
        assertEquals(8450.0, t.balance)
    }

    @Test fun fraudWarningTextDoesNotHideTransaction() {
        val t = assertNotNull(parse("AD-HDFCBK-S", "Rs.750.00 debited from A/c XX1234 to VPA zomato@hdfc. If you did not request this transaction, call 18002586161"))
        assertEquals(750.0, t.amount)
        assertEquals(Direction.DEBIT, t.direction)
    }

    @Test fun sbiDebitWithoutCurrencyMarker() {
        val t = assertNotNull(parse("AX-SBIUPI-S", "Dear UPI user A/C X9012 debited by 349.00 on date 04Dec26 trf to ZOMATO Refno 433812345678 -SBI"))
        assertEquals(349.0, t.amount)
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals("9012", t.account)
        assertEquals("ZOMATO", t.counterparty)
        assertEquals(Mode.UPI, t.mode)
        assertEquals("SBIUPI", t.bank)
    }

    @Test fun verbAmountWinsWhenOnlyBalanceHasCurrency() {
        val t = assertNotNull(parse("AX-SBIUPI-S", "Dear UPI user A/C X9012 debited by 349.00 on date 04Dec26 trf to ZOMATO Refno 433812345678. Avl Bal Rs 5,000.00 -SBI"))
        assertEquals(349.0, t.amount)
        assertEquals(5000.0, t.balance)
    }

    @Test fun sbiCreditWithoutCurrencyMarker() {
        val t = assertNotNull(parse("AX-SBIUPI-S", "Dear SBI UPI User, ur A/cX9012 credited by Rs500 on 04Dec26 by (Ref no 433899990000)"))
        assertEquals(500.0, t.amount)
        assertEquals(Direction.CREDIT, t.direction)
    }

    @Test fun ignoresOtpsRemindersAndOffers() {
        assertNull(parse("AD-HDFCBK-S", "OTP 123456 for txn of Rs 999 at FLIPKART. Do not share."))
        assertNull(parse("AD-HDFCBK-S", "Your credit card bill of Rs 5,400 is due on 10-12-26."))
        assertNull(parse("AX-BAJAJF-S", "You are eligible for a pre-approved loan of Rs 5,00,000. Apply now"))
        assertNull(parse("AD-PHONPE-S", "ramesh has requested Rs 300 from you on PhonePe"))
        assertNull(parse("AD-PAYTMB-S", "You have a UPI collect request of Rs 150 from shop@paytm. Approve in app."))
    }
}

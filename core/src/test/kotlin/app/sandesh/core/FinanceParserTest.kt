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

    // Credit card alerts: "Credit Card" in the text must not turn a spend into a credit.
    private fun assertCardSpend(from: String, body: String, amount: Double) {
        val t = assertNotNull(parse(from, body), body)
        assertEquals(Direction.DEBIT, t.direction, body)
        assertEquals(amount, t.amount, body)
    }

    private fun assertCardCredit(from: String, body: String, amount: Double) {
        val t = assertNotNull(parse(from, body), body)
        assertEquals(Direction.CREDIT, t.direction, body)
        assertEquals(amount, t.amount, body)
    }

    @Test fun creditCardSpendsAreDebits() {
        assertCardSpend("AD-HDFCBK-S", "Rs.1,499.00 spent on HDFC Bank Credit Card ending 4321 at AMAZON on 2026-12-03:14:22:11. Avl Lmt: Rs 98,501", 1499.0)
        assertCardSpend("AD-HDFCBK-S", "Txn Rs.850.00 On HDFC Bank Card 4321 At SWIGGY by UPI 433812345678 On 03-12", 850.0)
        assertCardSpend("JM-ICICIT-T", "INR 2,340.00 spent using ICICI Bank Card XX1122 on 03-Dec-26 on IND*AMAZON. Avl Limit: INR 1,20,000.00", 2340.0)
        assertCardSpend("VM-SBICRD-T", "Rs.1,200.00 spent on your SBI Credit Card ending 5566 at BIGBASKET on 03/12/26. Trxn. Not you? SMS BLOCK 5566 to 5676791", 1200.0)
        assertCardSpend("AX-AXISBK-T", "Transaction alert: INR 999 charged on Axis Bank Credit Card no. XX7788 at NETFLIX on 03-12-26. Avl Limit INR 45,000", 999.0)
        assertCardSpend("AD-AMEXIN-T", "Alert: You've spent INR 3,450.00 on your AMEX card ** 11005 at TAJ HOTELS on 3 December 2026 at 08:15 PM IST.", 3450.0)
        assertCardSpend("BP-KOTAKB-T", "Thank you for using your Kotak Credit Card x9988 for Rs 640.00 at ZOMATO on 03-Dec-2026.", 640.0)
        assertCardSpend("AD-HDFCBK-S", "Your HDFC Bank Credit Card XX4321 was used for Rs 2,000 at RELIANCE DIGITAL on 03-12-26. Avl Credit Limit Rs 96,501", 2000.0)
    }

    @Test fun creditCardRefundsAreCredits() {
        assertCardCredit("JM-ICICIT-T", "Refund of INR 499.00 from AMAZON has been credited to your ICICI Bank Credit Card XX1122.", 499.0)
        assertCardCredit("AX-AXISBK-T", "Reversal of Rs 999 on your Axis Bank Credit Card XX7788 at NETFLIX has been processed.", 999.0)
    }

    // Paying the card bill moves money between your own accounts: neither spent nor received.
    private fun assertTransfer(from: String, body: String, amount: Double) {
        val t = assertNotNull(parse(from, body), body)
        assertEquals(Direction.TRANSFER, t.direction, body)
        assertEquals(amount, t.amount, body)
    }

    @Test fun creditCardBillPaymentsAreTransfers() {
        // The card issuer's side
        assertTransfer("AD-HDFCBK-S", "Payment of Rs 13,054.00 received towards your HDFC Bank Credit Card ending 4321 on 04-12-26.", 13054.0)
        assertTransfer("VM-SBICRD-T", "Thank you for the payment of Rs 8,000.00 towards your SBI Credit Card ending 5566.", 8000.0)
        assertTransfer("JM-ICICIT-T", "Dear Customer, Payment of INR 13,054.00 has been credited to your ICICI Bank Credit Card XX1122 on 04-Dec-26.", 13054.0)
        assertTransfer("AX-AXISBK-T", "We have received payment of Rs 13054 for your Axis Bank Credit Card XX7788. Available limit INR 45,000", 13054.0)
        assertTransfer("BP-KOTAKB-T", "Your Kotak Credit Card x9988 has been credited with Rs 13,054.00 towards card payment on 04-Dec-2026.", 13054.0)
        assertTransfer("AD-AMEXIN-T", "We have received your payment of INR 13,054.00 for your AMEX card ** 11005. Thank you.", 13054.0)
        // The bank account's side
        assertTransfer("AD-HDFCBK-S", "Rs.13,054.00 debited from A/c XX1234 on 04-12-26 towards HDFC Bank Credit Card XX4321. Avl Bal Rs 20,000.00", 13054.0)
        assertTransfer("VM-SBIINB-S", "Your A/c X5678 is debited with INR 13,054.00 on 04-12-26 for CREDIT CARD BILLPAY. Avl Bal INR 39,256.00", 13054.0)
        assertTransfer("AX-KOTAKB-S", "Sent Rs.13,054.00 from Kotak Bank AC X3344 to cred.club@axisb on 04-12-26. UPI Ref 1234.", 13054.0)
        assertTransfer("JM-ICICIB-S", "ICICI Bank Acct XX001 debited for Rs 13,054.00 on 04-Dec-26; CC Payment for card XX1122 credited.", 13054.0)
    }

    @Test fun ordinarySpendsAndCreditsAreNotTransfers() {
        assertCardSpend("AD-HDFCBK-S", "Rs.1,499.00 spent on HDFC Bank Credit Card ending 4321 at AMAZON on 2026-12-03:14:22:11. Avl Lmt: Rs 98,501", 1499.0)
        assertEquals(Direction.CREDIT, parse("VM-SBIINB-S", "Your A/c X5678 is credited with INR 45,000.00 on 01-12-26 by NEFT from ACME PVT LTD.")?.direction)
        assertEquals(Direction.DEBIT, parse("AD-HDFCBK-S", "Rs.499.00 debited from A/c XX1234 to VPA swiggy@icici. UPI Ref 433211.")?.direction)
        // A purchase reported as a "successful payment" is still a spend.
        assertCardSpend("AD-HDFCBK-S", "Payment of Rs 500.00 successful at AMAZON using your HDFC Bank Debit Card XX4321 on 04-12-26.", 500.0)
        assertCardSpend("JM-ICICIT-T", "Payment of INR 750.00 processed at SWIGGY using your ICICI Bank Credit Card XX1122.", 750.0)
    }

    @Test fun ignoresOtpsRemindersAndOffers() {
        assertNull(parse("AD-HDFCBK-S", "OTP 123456 for txn of Rs 999 at FLIPKART. Do not share."))
        assertNull(parse("AD-HDFCBK-S", "Your credit card bill of Rs 5,400 is due on 10-12-26."))
        assertNull(parse("AX-BAJAJF-S", "You are eligible for a pre-approved loan of Rs 5,00,000. Apply now"))
        assertNull(parse("AD-PHONPE-S", "ramesh has requested Rs 300 from you on PhonePe"))
        assertNull(parse("AD-PAYTMB-S", "You have a UPI collect request of Rs 150 from shop@paytm. Approve in app."))
    }

    @Test fun failedPaymentsAreNotSpends() {
        assertNull(parse("AD-HDFCBK-S", "Transaction of Rs. 499.00 at SWIGGY using Card XX1234 failed."))
        assertNull(parse("AD-ICICIB-S", "Your txn of INR 2,000.00 on card XX1122 was declined due to insufficient balance."))
        assertNull(parse("VM-SBIUPI-S", "UPI payment of Rs 150 to shop@ybl is unsuccessful. Amount debited will be refunded."))
        assertNull(parse("AD-HDFCBK-S", "Txn of Rs 499.00 failed. Amount has not been credited to the merchant."))
        assertNull(parse("AD-ICICIB-S", "Payment of INR 300 to shop@ybl failed and will not be credited."))
        // The refund for a failed payment is money back in.
        val refund = assertNotNull(parse("AD-HDFCBK-S", "Rs 499.00 debited for the failed txn has been reversed to your A/c XX1234."))
        assertEquals(Direction.CREDIT, refund.direction)
        assertEquals(499.0, refund.amount)
    }

    @Test fun billPaymentsMentioningTheStatementStillCount() {
        assertTransfer("AD-HDFCBK-S", "Payment of Rs 5,000.00 received towards your HDFC Bank Credit Card ending 4321 statement. Thank you.", 5000.0)
        assertNull(parse("AD-HDFCBK-S", "Statement for HDFC Bank Credit Card XX4321: total Rs 5,400, minimum amount Rs 270."))
    }

    @Test fun aTimeIsNotASpend() {
        assertTransfer("AD-AMEXIN-T", "We have received your payment of INR 13,054.00 for your AMEX card ** 11005 at 10:30 AM. Thank you.", 13054.0)
    }

    @Test fun debitWithShareOtpFooterStillCounts() {
        val t = parse("AD-HDFCBK-S", "Rs 500.00 debited from A/c XX1234 to VPA swiggy@icici. Never share OTP/PIN with anyone")
        assertEquals(500.0, t?.amount)
        assertEquals(Direction.DEBIT, t?.direction)
        assertNotNull(parse("AX-ICICIB-S", "INR 1,250 spent on ICICI Bank Card XX9876 at AMAZON. Do not share your OTP, PIN or CVV"))
        assertNotNull(parse("AD-HDFCBK-S", "Rs 300 debited from A/c XX1234 to VPA zomato@hdfc. Do not share your PIN or OTP"))
        assertNotNull(parse("AD-SBIINB-S", "Rs 300 debited from A/c XX1234 to VPA zomato@sbi. Never share PIN and OTP with anyone"))
    }

    @Test fun pinOrOtpFootersAndOwnAccountIsNotTheMerchant() {
        val sbi = assertNotNull(parse("AD-SBIINB", "Rs.350.00 debited from A/c XX5566 on 08Dec26 to Swiggy. Avl Bal Rs.12,340.50. Do not share your PIN or OTP with anyone - SBI"))
        assertEquals(350.0, sbi.amount)
        val hdfc = assertNotNull(parse("VM-HDFCBK", "Rs 410.00 debited from a/c XX4321 on 08-12-26 to VPA zomato@hdfc. UPI Ref 512345678902. Do not share your PIN or OTP with anyone"))
        assertEquals(410.0, hdfc.amount)
        assertNotNull(parse("AD-HDFCBK-S", "Rs 220 debited from A/c XX1234 to VPA a@ybl. Do not share your PIN, CVV, or OTP"))
        assertNotNull(parse("AD-HDFCBK-S", "Rs 220 debited from A/c XX1234 to VPA a@ybl. Never share UPI PIN/OTP"))
        assertNotNull(parse("AD-HDFCBK-S", "Rs 220 debited from A/c XX1234 to VPA a@ybl. Do not share MPIN or OTP"))
        val icici = assertNotNull(parse("AX-ICICIB-S", "INR 649.00 debited from ICICI Bank Acct XX7788 on 08-Dec-26 towards Netflix. Not you? Call toll-free 18001080"))
        assertEquals("Netflix", icici.counterparty)
    }
}

class CardLimitTest {
    @Test fun foreignSpendIsNotReadAsTheRupeeLimit() {
        // A real ICICI alert: the only rupee figure is the card's remaining limit.
        kotlin.test.assertNull(FinanceParser.parse("VM-ICICIT-S", "USD 19.81 spent on ICICI Bank Card XX9003 on 30-Oct-23 on GOOGLE *Google Play. Avl Limit: INR 9,38,985.26. If not you, call 1800 2662/SMS BLOCK 9003 to 9215676766."))
    }

    @Test fun rupeeSpendSkipsTheLimit() {
        val t = kotlin.test.assertNotNull(FinanceParser.parse("VM-ICICIT-S", "INR 1,250.00 spent on ICICI Bank Card XX9003 on 30-Oct-23 at SWIGGY. Avl Limit: INR 9,38,985.26. If not you, call 1800 2662."))
        kotlin.test.assertEquals(1250.0, t.amount)
        kotlin.test.assertEquals(Direction.DEBIT, t.direction)
    }

    @Test fun limitBeforeTheSpend() {
        val t = kotlin.test.assertNotNull(FinanceParser.parse("AX-HDFCBK-S", "Available limit Rs 50,000.00. Rs 500 spent on HDFC Bank Credit Card XX1234 at AMAZON on 01-12-26."))
        kotlin.test.assertEquals(500.0, t.amount)
    }
}

class BlockedAndPassbookTest {
    @Test fun withheldPaymentIsNotASpend() {
        val body = "Dear Customer, your transaction of INR 37.93 on ICICI Bank Credit Card XX4005 at GOOGLE has been withheld due to security reasons. Call 18001080 if not done by you."
        assertNull(FinanceParser.parse("AX-ICICIB", body))
    }

    @Test fun paymentOnHoldIsNotASpend() {
        assertNull(FinanceParser.parse("AX-HDFCBK", "Txn of Rs 2,000 at AMAZON on HDFC Bank Card 1234 is on hold. Reply Y to approve."))
    }

    @Test fun epfoPassbookBalanceIsSkipped() {
        val body = "Dear 1001XXXX4321, your passbook balance against MHBAN0012345000 is Rs. 8,63,740/-. Contribution of Rs. 3,600/- for due month 092023 has been received."
        assertNull(FinanceParser.parse("VM-EPFOHO", body))
    }

    @Test fun ordinaryCardSpendStillParses() {
        val t = FinanceParser.parse("AX-ICICIB", "INR 267.30 spent on ICICI Bank Card XX4005 on 30-Oct-23 at SWIGGY. Avl Limit: INR 9,38,000.00")
        assertEquals(267.30, t!!.amount, 0.001)
        assertEquals(Direction.DEBIT, t.direction)
    }
}

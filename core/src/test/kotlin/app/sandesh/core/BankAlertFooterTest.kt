package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Bank alerts from the 0.12.4 end-to-end test that were read as OTPs or left out of Finance. */
class BankAlertFooterTest {
    private val withdrawal =
        "Rs.2000 withdrawn from HDFC Bank Card x1234 at +ATM MG ROAD on 2026-12-05. Never share your OTP. Not you? SMS BLOCK 1234 to 919951860002"

    @Test fun aDebitWithAnOtpWarningIsNotAnOtp() {
        listOf(
            withdrawal,
            "INR 700.00 debited from A/c no. XX4321. Bank never asks for your OTP or PIN. Not you? SMS BLOCK 4321",
            "Sent Rs.499.00 from A/C *1234 to SWIGGY. Do not share OTP/CVV with anyone. SMS BLOCK 1234",
        ).forEach { body ->
            assertNull(OtpExtractor.extract(body), body)
            assertFalse(OtpExtractor.mayAutoDelete("AX-HDFCBK-T", body), body)
            assertEquals(Category.TRANSACTIONS, Classifier.classify("AX-HDFCBK-S", body), body)
            assertNotNull(FinanceParser.parse("AX-HDFCBK-S", body), body)
        }
        assertEquals(2000.0, FinanceParser.parse("AX-HDFCBK-T", withdrawal)!!.amount)
    }

    @Test fun realCodesAreStillFound() {
        mapOf(
            "Use 482913 to log in to NetBanking. Do not share OTP with anyone." to "482913",
            "Use 482913 to authorise Rs.500.00 to be debited from A/c XX1234. Never share your OTP." to "482913",
            "739201 is your OTP for txn of INR 2500.00 at Flipkart. Do not share your OTP with anyone." to "739201",
            "OTP is 551234 for Rs 900 to be spent on Card XX1234. Bank never asks for OTP." to "551234",
        ).forEach { (body, code) ->
            assertEquals(code, OtpExtractor.extract(body), body)
            assertEquals(Category.OTP, Classifier.classify("AX-HDFCBK-S", body), body)
        }
    }

    @Test fun unionBankAmountsWithAColon() {
        val body = "A/c *3344 Debited for Rs:600.00 on 05-12-2026 10:20:30 by Mob Bk ref no 434012345678 Avl Bal Rs:12000.00.If not you, Call 1800222243 -Union Bank of India"
        val t = assertNotNull(FinanceParser.parse("AX-UNIONB-S", body))
        assertEquals(600.0, t.amount)
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals("3344", t.account)
        assertEquals(12000.0, t.balance)
        assertEquals(12000.0, AccountParser.parse("AX-UNIONB-S", body)?.balance)
    }

    @Test fun bankOfBarodaDrAndCr() {
        val debit = assertNotNull(FinanceParser.parse("AX-BOBSMS-S", "Rs.250.00 Dr. from A/C XXXXXX1122 and Cr. to abc@okaxis. Ref:434012345678. AvlBal:Rs10234.50(2026:12:05 10:11:12). Not you? Call 18005700/5000-BOB"))
        assertEquals(250.0, debit.amount)
        assertEquals(Direction.DEBIT, debit.direction)
        assertEquals("1122", debit.account)
        assertEquals(10234.5, debit.balance)
        assertEquals("abc@okaxis", debit.counterparty)

        val credit = assertNotNull(FinanceParser.parse("AX-BOBSMS-S", "Rs.800.00 Cr. to A/C XXXXXX1122. Ref:434012345679. AvlBal:Rs11034.50"))
        assertEquals(Direction.CREDIT, credit.direction)
    }

    @Test fun sbiDebitCardByTransactionNumber() {
        val t = assertNotNull(FinanceParser.parse("AD-ATMSBI-S", "Dear Customer, transaction number 5432 for Rs.3000 by SBI Debit Card X1234 done at 12345678 on 05Dec26 at 10:20:30. If not done forward this SMS to 7400165218/ call 1800111109 or 9449112211 to block card."))
        assertEquals(3000.0, t.amount)
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals("1234", t.account)
        assertEquals(Mode.CARD, t.mode)
        assertNull(t.counterparty)
    }

    @Test fun advertWordsInAFooterDoNotHideARealSpend() {
        listOf(
            "Rs 5,000 spent on HDFC Bank Card XX1234 at CROMA on 05-12-26. Eligible for EMI. T&C apply.",
            "Rs 500 debited from A/c XX1234 to VPA swiggy@icici. Cashback offer: 10% off on next order, T&C apply",
            "Rs 500 paid from A/c XX1234 to VPA swiggy@icici. Cashback offer, T&C apply",
            "Paid Rs.899.00 to AMAZON using Card XX1234. Eligible for EMI.",
        ).forEach { body ->
            assertEquals(Category.TRANSACTIONS, Classifier.classify("AX-HDFCBK-S", body), body)
            assertEquals(Direction.DEBIT, assertNotNull(FinanceParser.parse("AX-HDFCBK-S", body), body).direction, body)
        }
    }

    @Test fun anOfferForPayingWithACardIsStillADeal() {
        val offer = "Rs 500 cashback offer when your bill is paid with Card XX1234! T&C apply"
        assertEquals(Category.PROMOTIONS, Classifier.classify("AX-HDFCBK-S", offer))
        assertNull(FinanceParser.parse("AX-HDFCBK-S", offer))
    }

    /** "Apply now" pushes something, even next to a card number and "credited"; "T&C apply" doesn't. */
    @Test fun applyNowIsAnAdvert() {
        listOf(
            "Rs 500 cashback credited to Card XX1234 on your first EMI! Apply now",
            "Flat 20% off! Rs 5,00,000 credited to A/c XX1234 in 5 mins. Apply now",
        ).forEach { body ->
            assertEquals(Category.PROMOTIONS, Classifier.classify("AX-HDFCBK-S", body), body)
            assertNull(FinanceParser.parse("AX-HDFCBK-S", body), body)
        }
        assertNotNull(FinanceParser.parse("AX-HDFCBK-S", "Rs 900 debited from Card XX1234 at CROMA. Offer T&C apply for EMI."))
    }

    /** A bank often adds an EMI offer to a real spend. The spend counts, whatever is sold after it. */
    @Test fun aRealSpendWithAnEmiOfferCounts() {
        mapOf(
            "Rs 5,000 spent on HDFC Bank Card XX1234 at CROMA on 05-12-26. Convert to EMI, apply now" to 5000.0,
            "INR 12,499.00 spent using ICICI Bank Card XX7001 on 05-Dec-26 at FLIPKART. Convert to EMI. Apply online" to 12499.0,
            "Spent Rs.8999 on Card XX1234 at AMAZON. Get Rs 500 cashback on EMI, apply today" to 8999.0,
            "A/c XX1234 debited for Rs 700.00 on 05-12-26. Need a credit card? Apply now" to 700.0,
            "Rs.2000 has been withdrawn from Card XX1234. Apply for a loan at your branch" to 2000.0,
            "Rs 5,000 spent on Card XX1234 at CROMA on 05-12-26 Not you? Call 18002586161. Convert to EMI, apply now" to 5000.0,
            // Some cards have an offer word in their name.
            "Your Cashback SBI Card XX1234 was used: Rs 5,000 spent at CROMA. Convert to EMI, apply now" to 5000.0,
            "Your Rewards Credit Card XX1234 is charged Rs 5,000 at CROMA. Convert to EMI, apply now" to 5000.0,
            "Alert for Card XX1234: Rs 5,000 spent at CROMA. Convert to EMI, apply now" to 5000.0,
        ).forEach { (body, amount) ->
            assertEquals(Category.TRANSACTIONS, Classifier.classify("AX-HDFCBK-S", body), body)
            val t = assertNotNull(FinanceParser.parse("AX-HDFCBK-S", body), body)
            assertEquals(amount, t.amount, body)
            assertEquals(Direction.DEBIT, t.direction, body)
        }
    }

    /** Offers about spending are not a spend. */
    @Test fun offersForSpendingAreStillAdverts() {
        listOf(
            "Flat 20% off when Rs 5,000 is spent on Card XX1234. Apply now",
            "Earn 5X points on every Rs 100 spent on Card XX1234! Apply now",
            "Get Rs 500 cashback if you have spent Rs 5,000 on Card XX1234. Apply now",
            "10% off on minimum Rs 3,000 spent using Card XX1234. Apply today",
            "Rs 5,000 spent on Card XX1234? Win a voucher. Apply now",
            // The offer leads into the amount, in the same sentence.
            "Get Rs 500 cashback on Rs 5,000 spent on Card XX1234! Apply now",
            "Flat 10% off on Rs 5,000 spent on Card XX1234. Apply now",
            "Earn 5X rewards on Rs 5,000 spent using Card XX1234. Apply today",
            "Extra 10 % off with Rs 5,000 spent on Card XX1234. Apply now",
        ).forEach { body ->
            assertEquals(Category.PROMOTIONS, Classifier.classify("AX-HDFCBK-S", body), body)
            assertNull(FinanceParser.parse("AX-HDFCBK-S", body), body)
        }
    }

    /** "hrs. 5000" is not five thousand rupees. */
    @Test fun wordsEndingInRsAreNotACurrency() {
        listOf(
            "Within 24 hrs 5000 customers debited Card XX1234. T&C apply",
            "Valid for 24 hrs. 5000 points credited to Card XX1234. T&C apply",
            "Special offers 5000 points credited to Card XX1234",
        ).forEach { assertNull(FinanceParser.parse("AX-HDFCBK-S", it), it) }
        // A capital R still starts "Rs" when the bank leaves out a space.
        val glued = assertNotNull(FinanceParser.parse("AX-HDFCBK-S", "A/c XX1234 debited forRs.500.00 on 05-12-26. AvlBalRs10234.50"))
        assertEquals(500.0, glued.amount)
        assertEquals(10234.5, glued.balance)
    }

    @Test fun sbiDebitCardWithAFooter() {
        val body = "Dear Customer, transaction number 5432 for Rs.3000 by SBI Debit Card X1234 done at 12345678 on 05Dec26. Never share your OTP. T&C apply"
        assertNull(OtpExtractor.extract(body))
        assertEquals(3000.0, assertNotNull(FinanceParser.parse("AD-ATMSBI-S", body)).amount)
        assertEquals("482913", OtpExtractor.extract("Use 482913 for transaction number 5432 for Rs.3000 by SBI Debit Card X1234. Never share your OTP."))
    }

    @Test fun yourOwnCardIsNotTheMerchant() {
        assertNull(FinanceParser.parse("AX-HDFCBK-T", withdrawal)!!.counterparty)
        assertEquals("SWIGGY", FinanceParser.parse("AX-HDFCBK-S", "Rs.499 debited from HDFC Bank Card x1234 at SWIGGY on 05-12-26")!!.counterparty)
    }

    @Test fun advertsAreStillNotTransactions() {
        listOf(
            "Get Rs 5,00,000 credited to your A/c XX1234 today. Apply now",
            "You are eligible for Rs 2,00,000. Money will be credited to A/c XX1234. Apply now",
            "Pre-approved loan of Rs 3,00,000 credited in minutes to A/c XX1234. Apply",
            "Rs 5 lakh credited in 10 minutes! Apply for a loan",
            "Within 24 hrs: 5000 customers debited. Apply",
        ).forEach { assertNull(FinanceParser.parse("AX-HDFCBK-S", it), it) }
    }
}

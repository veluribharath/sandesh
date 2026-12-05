package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SenderParserTest {
    @Test fun dltHeaderWithSuffix() {
        val s = SenderParser.parse("AX-HDFCBK-S")
        assertIs<Sender.Business>(s)
        assertEquals("HDFCBK", s.entity)
        assertEquals(MessageType.SERVICE, s.type)
    }

    @Test fun dltHeaderWithoutSuffix() {
        val s = SenderParser.parse("vm-amazon")
        assertIs<Sender.Business>(s)
        assertNull(s.type)
    }

    @Test fun phoneNumbersArePeople() {
        assertIs<Sender.Person>(SenderParser.parse("+919876543210"))
        assertIs<Sender.Person>(SenderParser.parse("98765 43210"))
    }
}

class OtpExtractorTest {
    @Test fun typicalBankOtp() {
        assertEquals("482913", OtpExtractor.extract("482913 is your OTP for txn of Rs 1,500.00 at AMAZON on card XX1234. Do not share."))
    }

    @Test fun codeAfterKeyword() {
        assertEquals("7781", OtpExtractor.extract("Your verification code is 7781. Valid for 10 minutes."))
    }

    @Test fun splitCode() {
        assertEquals("123456", OtpExtractor.extract("Use 123-456 as your one time password to log in."))
    }

    @Test fun ignoresAmountsAndCardEndings() {
        assertEquals("90210", OtpExtractor.extract("OTP for payment of INR 2500 on card ending 4321 is 90210"))
    }

    @Test fun codesThatAreNotOtps() {
        assertNull(OtpExtractor.extract("Use promo code 2025 to get 20% off on your next order"))
        assertNull(OtpExtractor.extract("Delivery to PIN code 560001 is now available"))
        assertNull(OtpExtractor.extract("Your security code for card ending in 4321 has changed"))
        assertNull(OtpExtractor.extract("Card ends with 9876: your security code was reset"))
    }

    @Test fun onlySureOtpsCanBeDeleted() {
        assertTrue(OtpExtractor.isSurelyOtp("482913 is your OTP for login. Do not share."))
        assertTrue(OtpExtractor.isSurelyOtp("Your code is 7781."))
        // A bare "code" still sorts into OTPs, but is never deleted automatically.
        assertFalse(OtpExtractor.isSurelyOtp("Use code 2025 at checkout"))
    }

    @Test fun noKeywordNoOtp() {
        assertNull(OtpExtractor.extract("Rs 500 debited from A/c XX4455 on 03-12-26. Avl bal Rs 12,000"))
    }
}

class ClassifierTest {
    private fun cat(from: String, body: String) = Classifier.classify(from, body)

    @Test fun otpBeatsEverything() =
        assertEquals(Category.OTP, cat("JD-ICICIT-T", "Dear customer, 551234 is the OTP for your transaction."))

    @Test fun personal() =
        assertEquals(Category.PERSONAL, cat("+919812345678", "Reached home, call me when free"))

    @Test fun promoSuffix() =
        assertEquals(Category.PROMOTIONS, cat("VK-MYNTRA-P", "Big sale! Flat 50% off"))

    @Test fun bankDebitIsTransaction() =
        assertEquals(Category.TRANSACTIONS, cat("AD-HDFCBK-S", "Rs.499.00 debited from a/c **1234 to VPA swiggy@icici. UPI Ref 4321"))

    @Test fun serviceHeaderMarketingIsPromotion() =
        assertEquals(Category.PROMOTIONS, cat("AX-AIRTEL-S", "Exclusive offer! Upgrade to 5G plan, click here"))

    @Test fun deliveryUpdateIsTransaction() =
        assertEquals(Category.TRANSACTIONS, cat("BZ-DLHVRY-S", "Your package will be delivered today"))

    @Test fun oldHeaderPromoByWords() =
        assertEquals(Category.PROMOTIONS, cat("VM-ZOMATO", "Hungry? Get 60% off with coupon YUM60"))

    @Test fun preApprovedLoanIsPromotion() =
        assertEquals(Category.PROMOTIONS, cat("AX-BAJAJF-S", "You have a pre-approved loan of Rs 5,00,000. Apply now"))
}

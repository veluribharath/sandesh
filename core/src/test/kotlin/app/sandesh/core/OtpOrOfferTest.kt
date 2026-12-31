package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Codes with letters in front ("G-482913"), and offers whose code is a number ("Use code 2025"). */
class OtpOrOfferTest {
    private val sender = "AX-GOOGLE-S"

    private fun assertOtp(code: String, body: String) {
        assertEquals(code, OtpExtractor.extract(body), body)
        assertEquals(Category.OTP, Classifier.classify(sender, body), body)
    }

    private fun assertNotOtp(body: String, category: Category) {
        assertNull(OtpExtractor.extract(body), body)
        assertEquals(category, Classifier.classify(sender, body), body)
        assertFalse(OtpExtractor.mayAutoDelete(sender, body), body)
    }

    @Test fun codesJoinedToLettersOrPunctuation() {
        listOf(
            "G-482913 is your Google verification code.",
            "G-482913 is your Google verification code. Don't share your code with anyone.",
            "Your Google verification code is G-482913",
            "OTP-482913 for login",
            "OTP:482913 is valid for 10 min",
            "Your OTP is:482913",
        ).forEach { assertOtp("482913", it) }
        assertOtp("48291", "FB-48291 is your Facebook confirmation code")
        assertEquals(Category.OTP, Classifier.classify("+918000123456", "G-482913 is your Google verification code."))
    }

    @Test fun orderAndRequestNumbersAreNotCodes() {
        listOf(
            "Your OTP for request SR-123456 has expired",
            "SR-123456 is your complaint code",
            "HB-12345 is your hotel booking confirmation code",
            "OTP for booking AB-123456 will be sent shortly",
        ).forEach { assertNotOtp(it, Category.TRANSACTIONS) }
        assertOtp("482913", "OTP for order OD-12345 is 482913")
        assertOtp("4829", "Your order AB-123456 is confirmed. Share OTP 4829 with the rider")
    }

    @Test fun offerCodesAreNotOtps() {
        listOf(
            "Use code 2025 for 20% off",
            "Use code 2025 at checkout",
            "Domino's: Flat Rs. 100 off on large pizzas! Use code 2025. T&C apply",
            "Domino's: Use code 2025 on all pizzas. Delivery in 30 min. Order now",
            "Order confirmed. Flat 50% off, use code 4500 on your next order",
            "Save Rs 200 with code 4500",
            "Use code 4821 for Rs 100 cashback",
            // These could also be deleted by "Delete old OTPs" before.
            "Your code is 2025. Use it at checkout for 20% off",
            "Use code 2025 for 20% off. Never share your OTP with anyone",
            "Login with OTP and use code 2025 for 20% off",
        ).forEach { assertNotOtp(it, Category.PROMOTIONS) }
    }

    @Test fun realCodesNextToAnOfferStillCount() {
        listOf(
            "482913 is your OTP. Use code 2025 for 20% off",
            "Your OTP is 482913. Get 20% off on your next order",
            "Use code 482913 to log in and get 20% off",
            "Login with OTP 482913 and get 20% off",
            "Use code 482913. Do not share this code. Get 20% off",
            "Use 482913 to pay Rs 500 at BIG SALE. OTP valid for 10 min",
            "Your one-time password for the 20% off sale purchase is 482913",
            "Rs 500 off! Your verification code is 482913",
            "Your Zomato code: 482913. Get 50% off on your first order",
            "Use code 482913 for your card payment of Rs 999. T&C apply",
            "Your code is 482913. Use it to access your account. Get 20% off your first purchase.",
            "Your code is 482913. Use it on the app. Get 20% off your first purchase.",
            "Use code 482913 to access your account. Get 20% off your first purchase.",
            "Use code 482913 to continue. Get 20% off your first purchase.",
            "Use code 482913 to authorise your loan at 10% interest",
        ).forEach { assertOtp("482913", it) }
    }

    @Test fun aDoubtfulCodeIsShownButNeverDeleted() {
        val doubtful = "Your code is 7781. Get 50% off on your first order"
        assertOtp("7781", doubtful)
        assertFalse(OtpExtractor.mayAutoDelete(sender, doubtful))
        assertTrue(OtpExtractor.mayAutoDelete(sender, "Your code is 7781. Valid for 10 minutes. Offers await you!"))
        assertTrue(OtpExtractor.mayAutoDelete(sender, "G-482913 is your Google verification code."))
    }
}

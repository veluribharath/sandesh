package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BlockedBusinessTest {
    private fun shown(address: String, body: String) = assertTrue(BlockedBusiness.getsThrough(address, body), "$address: $body")
    private fun hidden(address: String, body: String) = assertFalse(BlockedBusiness.getsThrough(address, body), "$address: $body")

    @Test fun codesAlwaysGetThrough() {
        shown("AX-HDFCBK-S", "482913 is your OTP for login. Do not share it with anyone.")
        shown("VM-HDFCBK", "Use 482913 to log in to NetBanking. Do not share OTP with anyone.")
        shown("AD-AMAZON-P", "482913 is your verification code.")
        shown("AD-HDFCBK-T", "Use code 482913 to approve Rs 5,000 at SWIGGY.")
    }

    @Test fun moneyAndAccountAlertsGetThrough() {
        shown("AX-HDFCBK-S", "Rs.2000 withdrawn from HDFC Bank Card x1234 at MG ROAD on 2026-12-05. Not you? SMS BLOCK 1234 to 919951860002")
        shown("JD-HDFCBK-S", "Rs 5,000 spent on Credit Card XX1234 at CROMA. Convert to EMI, apply now")
        shown("AD-HDFCBK-S", "ICICI Bank Credit Card XX9876: Total amount due INR 4,200 is payable by 20th Dec. Ignore if paid.")
        shown("AD-HDFCBK-S", "Your cheque no 000123 has been returned due to insufficient funds.")
        shown("AD-HDFCBK-S", "A new payee RAHUL was added to your account. Not you? Click here to report.")
        shown("AD-HDFCBK-S", "Your NetBanking was accessed from a new device. If not done by you, call us now.")
        shown("AD-HDFCBK-S", "Your debit card has been blocked as requested.")
        shown("AD-HDFCBK", "Your loan EMI of Rs 8,200 is due on 05 Jan.")
        shown("AD-HDFCBK", "UPI payment of Rs 499 to SWIGGY failed. Money is safe in your account.")
        shown("AX-SOMEGV-G", "Free health camp on Sunday.")
    }

    @Test fun securityAlertsGetThroughHoweverTheyAreWorded() {
        for (text in listOf(
            "Your ATM PIN has been changed. Not you? Call 1800-202-6161 immediately.",
            "Your MPIN was reset from a new device. If not done by you, click here to lock access.",
            "Your transaction of Rs 5,000 at FLIPKART failed. If not done by you, call 1800-202-6161.",
            "Your Rs 4,500 transaction at AMAZON was declined due to insufficient funds. Click here to check.",
            "Card **1234 declined for Rs 4,500 at AMAZON. Click here to enable.",
            "Your AC XX1234 has been locked. Click here to unlock.",
            "Password change requested. If you did not request this, click here.",
            "If you didn't make this payment, click to report it.",
            "Rs 500 debited via UPI to SWIGGY. Offer: 20% off your next order, apply now",
        )) { shown("AX-HDFCBK-S", text); shown("VM-HDFCBK", text) }
        hidden("VM-HDFCBK", "Get your new device at 20% off. Shop now.")
    }

    @Test fun accountNewsGetsThroughButAccountAdvertsDoNot() {
        for (text in listOf(
            "Your e-statement for Dec is ready. Statement sent to your email.",
            "Your electricity bill for December is Rs 1,240.",
            "Your loan application has been approved.",
            "Update your KYC by 31 Jan to avoid account suspension.",
            "Your insurance premium of Rs 5,000 is due on 10 Jan.",
        )) shown("AD-HDFCBK-S", text)
        for ((from, text) in listOf(
            "AD-BFLFIN-S" to "Dear Customer, you are eligible for a Personal Loan of Rs 5,00,000 at 10.5% p.a. Call 1800-123-4567 to know more.",
            "VM-HDFCBK" to "Dear Customer, you are eligible for a Personal Loan of Rs 5,00,000 at 10.5% p.a. Call 1800-123-4567 to know more.",
            "AD-HDFCBK-S" to "Get a lifetime-zero-fee HDFC Bank Credit Card and earn 5X reward points on every spend. Visit hdfcbank.com",
            "AD-BFLFIN-S" to "Your loan of Rs 5,00,000 is pre approved. Call 1800-123-4567.",
            "AD-MYNTRA-S" to "Your Myntra account has 200 SuperCoins waiting for you! Check out our new styles.",
            "AD-MYNTRA-S" to "Sign in to your account to see our new premium collection.",
            "AD-PHONPE-S" to "Pay your electricity bill via PhonePe UPI and earn cashback!",
        )) hidden(from, text)
    }

    /** A real bill often ends in a link and an offer, which would sort it into Deals. */
    @Test fun aPitchInTheFooterDoesNotHideABill() {
        for (text in listOf(
            "Your credit card bill of Rs 4,200 is due on 05 Jan. Click https://hdfcbk.io/p to pay.",
            "Your loan EMI of Rs 8,200 is due on 05 Jan. Pay online and earn reward points. Know more at hdfcbank.com",
            "Your insurance premium is overdue. Pay now and get 5% off your next renewal.",
            "Update your KYC by 31 Jan to avoid account suspension. Know more at hdfcbank.com",
            "Your e-statement for Dec is ready. To know more, visit hdfcbank.com",
            "Refund of Rs 499 has been processed to your account. Click here to view. Explore new offers.",
        )) { shown("AD-HDFCBK-S", text); shown("VM-HDFCBK", text) }
    }

    @Test fun walletsAreHeldToTheSameRule() {
        for (from in listOf("AD-PAYTM-S", "VM-PHONPE", "AD-AMAZNP-S")) {
            hidden(from, "We miss you! Come back to us.")
            hidden(from, "Your order is out for delivery.")
            shown(from, "Rs 250 paid to CHAI POINT from your wallet. Balance: Rs 1,200")
            shown(from, "Rs 500 added to your wallet.")
        }
        hidden("AD-MYNTRA-S", "Your Myntra wallet has 200 SuperCoins waiting!")
    }

    @Test fun anOldCodeDoesNotKeepTheChatForLong() {
        val otp = "482913 is your OTP for login. Do not share it with anyone."
        val debit = "Rs.2000 debited from A/c XX1234 on 05-12-26."
        fun keeps(text: String, since: Int) = BlockedBusiness.keepsChat("AD-HDFCBK-S", text, since)
        assertTrue(keeps(otp, 1), "one advert later the code is still at hand")
        assertFalse(keeps(otp, 2))
        assertTrue(keeps(debit, 20))
    }

    @Test fun advertsAreHidden() {
        hidden("AD-HDFCBK-P", "Pre-approved personal loan of Rs 5,00,000! Apply now.")
        hidden("AD-HDFCBK-S", "Get Rs 5,00,000 credited to your A/c XX1234 today. Apply now for an instant loan.")
        hidden("VM-HDFCBK", "Mega sale! Flat 50% off with your HDFC Bank Credit Card. Shop now.")
        hidden("VM-HDFCBK", "Upgrade your account to Gold and enjoy exclusive deals.")
        hidden("AD-MYNTRA-P", "Use code 2025 for 20% off everything.")
        hidden("AD-MYNTRA-S", "Your order is out for delivery.")
        hidden("AD-MYNTRA", "We miss you! New styles are here.")
    }
}

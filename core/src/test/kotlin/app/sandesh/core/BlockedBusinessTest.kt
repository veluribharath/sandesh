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

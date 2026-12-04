package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SpamDetectorTest {
    private fun spam(address: String, body: String) = assertNotNull(SpamDetector.check(address, body), body)
    private fun ham(address: String, body: String) = assertNull(SpamDetector.check(address, body), body)

    @Test fun commonScamsFromPhoneNumbers() {
        spam("+919812345678", "Dear customer your SBI YONO account will be blocked today. Update your PAN card immediately: http://sbi-kyc-update.xyz/login")
        spam("+918765432109", "Dear Consumer, your electricity power will be disconnected tonight at 9.30 pm because your previous month bill was not updated. Please immediately contact our electricity officer 9876543210")
        spam("+917000011111", "Congratulations! You have won Rs 25,00,000 in KBC lucky draw. To claim your prize WhatsApp 9123456789")
        spam("+916000022222", "Part time job, earn Rs 3000-8000 daily from home by liking YouTube videos. Contact wa.me/919000000000")
        spam("+919000033333", "Your KYC is pending. Your Paytm wallet will be suspended. Click bit.ly/3xYzAbC to verify")
        spam("+919000044444", "Install to get instant loan of Rs 50,000 approved in 5 minutes, download app: http://45.67.12.9/loan.apk")
    }

    @Test fun reasonsReadPlainly() {
        assertEquals(
            "Threatens to cut your electricity",
            SpamDetector.check("+918765432109", "Your electricity will be disconnected tonight. Call 9876543210")?.reason,
        )
    }

    @Test fun ordinaryMessagesStay() {
        ham("+919876543210", "Hi Appa, dinner at 8 tonight? Bringing the kids along")
        ham("+919845012345", "Check this out https://www.youtube.com/watch?v=abc")
        ham("+919845012345", "Did you update your PAN card details with the bank?") // no link, no number
        ham("+919845012345", "Call me when you reach, 9876543210")
    }

    @Test fun banksAndShopsAreTrusted() {
        ham("VM-HDFCBK-S", "Dear Customer, your KYC is due for update. Please visit your nearest branch or update via https://www.hdfcbank.com/kyc. Ignore if done.")
        ham("AX-ICICIB-T", "Rs.2,450.00 debited from A/c XX1234 to VPA swiggy@icici on 04-12-26. Not you? Call 18002662")
        ham("JD-AMAZON-P", "Big Billion Sale! Win exciting prizes. Shop now at amzn.in/d/abc")
        ham("VK-UIDAI-G", "Your Aadhaar will be suspended if not linked. Visit uidai.gov.in")
        ham("AX-HDFCBK-S", "123456 is your OTP for transaction at AMAZON. Do not share. Visit hdfcbank.com")
    }

    @Test fun businessHeadersWithDangerousLinksAreFlagged() {
        spam("AX-SBIBNK", "Your SBI account is blocked. Update KYC at http://sbi-online.top/kyc")
        spam("VM-OFFERS", "You have won a gift card worth Rs 10,000! Claim now bit.ly/xyz123 urgent")
    }
}

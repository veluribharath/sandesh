import XCTest
@testable import SandeshKit

// Ported from the Android app's core/src/test ClassifierTest.kt, so both apps sort the same way.

final class SenderParserTests: XCTestCase {
    func testDltHeaderWithSuffix() {
        XCTAssertEqual(SenderParser.parse("AX-HDFCBK-S"), .business(entity: "HDFCBK", type: .service))
    }

    func testDltHeaderWithoutSuffix() {
        XCTAssertEqual(SenderParser.parse("vm-amazon"), .business(entity: "AMAZON", type: nil))
    }

    func testPhoneNumbersArePeople() {
        XCTAssertTrue(SenderParser.parse("+919876543210").isPerson)
        XCTAssertTrue(SenderParser.parse("98765 43210").isPerson)
    }

    func testFormattedPhoneNumbersArePeople() {
        XCTAssertTrue(SenderParser.parse("+1 (555) 123-4567").isPerson)
        XCTAssertTrue(SenderParser.parse("(415) 555-0199").isPerson)
        XCTAssertTrue(SenderParser.parse("+91\u{00A0}98765\u{00A0}43210").isPerson)
        XCTAssertEqual(SenderKey.of("+91\u{00A0}98765\u{00A0}43210"), SenderKey.of("9876543210"))
        // So a friend's "gate code" stays theirs.
        XCTAssertEqual(Classifier.classify("(415) 555-0199", "My gate code is 4582"), .personal)
    }

    func testShortCodesAreNotPeople() {
        XCTAssertEqual(SenderParser.parse("56161"), .unknown(raw: "56161"))
    }

    func testBareEntity() {
        XCTAssertEqual(SenderParser.parse("HDFCBK"), .business(entity: "HDFCBK", type: nil))
    }
}

final class SenderKeyTests: XCTestCase {
    func testSameBankThroughDifferentHeaders() {
        XCTAssertEqual(SenderKey.of("AX-HDFCBK-S"), SenderKey.of("VM-HDFCBK-T"))
        XCTAssertEqual(SenderKey.of("AX-HDFCBK-S"), SenderKey.of("JD-HDFCBK"))
        XCTAssertEqual(SenderKey.of("AX-HDFCBK-S"), SenderKey.of("HDFCBK"))
    }

    func testDifferentBanksDiffer() { XCTAssertNotEqual(SenderKey.of("AX-HDFCBK-S"), SenderKey.of("AX-ICICIB-S")) }

    func testPhoneNumberFormats() {
        XCTAssertEqual(SenderKey.of("+91 98765 43210"), SenderKey.of("9876543210"))
        XCTAssertEqual(SenderKey.of("+919876543210"), SenderKey.of("098765-43210"))
    }

    func testGroupIgnoresOrder() {
        XCTAssertEqual(SenderKey.of("+919876543210, +919812345678"), SenderKey.of("9812345678, 9876543210"))
    }

    func testLabels() {
        XCTAssertEqual(SenderKey.label(SenderKey.of("AX-HDFCBK-S")), "HDFC Bank")
        XCTAssertEqual(SenderKey.label(SenderKey.of("+919876543210")), "98765 43210")
    }
}

final class OtpExtractorTests: XCTestCase {
    func testTypicalBankOtp() {
        XCTAssertEqual(OtpExtractor.extract("482913 is your OTP for txn of Rs 1,500.00 at AMAZON on card XX1234. Do not share."), "482913")
    }

    func testCodeAfterKeyword() {
        XCTAssertEqual(OtpExtractor.extract("Your verification code is 7781. Valid for 10 minutes."), "7781")
    }

    func testSplitCode() {
        XCTAssertEqual(OtpExtractor.extract("Use 123-456 as your one time password to log in."), "123456")
    }

    func testIgnoresAmountsAndCardEndings() {
        XCTAssertEqual(OtpExtractor.extract("OTP for payment of INR 2500 on card ending 4321 is 90210"), "90210")
    }

    func testCodesThatAreNotOtps() {
        XCTAssertNil(OtpExtractor.extract("Use promo code 2025 to get 20% off on your next order"))
        XCTAssertNil(OtpExtractor.extract("Delivery to PIN code 560001 is now available"))
        XCTAssertNil(OtpExtractor.extract("Your security code for card ending in 4321 has changed"))
        XCTAssertNil(OtpExtractor.extract("Card ends with 9876: your security code was reset"))
    }

    func testOnlySureOtps() {
        XCTAssertTrue(OtpExtractor.isSurelyOtp("482913 is your OTP for login. Do not share."))
        XCTAssertTrue(OtpExtractor.isSurelyOtp("Your code is 7781."))
        XCTAssertFalse(OtpExtractor.isSurelyOtp("Use code 2025 at checkout"))
    }

    func testWordsEndingInOnOrRsBeforeTheCode() {
        XCTAssertEqual(OtpExtractor.extract("Your OTP for Amazon: 123456"), "123456")
        XCTAssertEqual(OtpExtractor.extract("OTP for login verification: 123456"), "123456")
        XCTAssertEqual(OtpExtractor.extract("OTP for authentication: 123456"), "123456")
        XCTAssertEqual(OtpExtractor.extract("Use code for transaction: 123456"), "123456")
        XCTAssertEqual(OtpExtractor.extract("OTP for orders: 123456"), "123456")
        XCTAssertNil(OtpExtractor.extract("Your OTP was sent for the txn on 1234"))
        XCTAssertNil(OtpExtractor.extract("OTP requested for amount ₹ 4500"))
    }

    func testCardEndingIsNeverTheCode() {
        XCTAssertNil(OtpExtractor.extract("OTP was sent for your account ending with 1234"))
    }

    func testEmojiBeforeTheCode() {
        XCTAssertEqual(OtpExtractor.extract("🔐🔐🔐🔐🔐🔐🔐🔐🔐🔐🔐🔐🔐🔐🔐🔐 Your OTP is 482913"), "482913")
    }

    func testNoKeywordNoOtp() {
        XCTAssertNil(OtpExtractor.extract("Rs 500 debited from A/c XX4455 on 03-12-26. Avl bal Rs 12,000"))
    }
}

final class ClassifierTests: XCTestCase {
    private func cat(_ from: String, _ body: String) -> SmsCategory { Classifier.classify(from, body) }

    func testOtpBeatsEverything() {
        XCTAssertEqual(cat("JD-ICICIT-T", "Dear customer, 551234 is the OTP for your transaction."), .otp)
    }

    func testPersonal() { XCTAssertEqual(cat("+919812345678", "Reached home, call me when free"), .personal) }

    func testPromoSuffix() { XCTAssertEqual(cat("VK-MYNTRA-P", "Big sale! Flat 50% off"), .promotions) }

    func testBankDebitIsTransaction() {
        XCTAssertEqual(cat("AD-HDFCBK-S", "Rs.499.00 debited from a/c **1234 to VPA swiggy@icici. UPI Ref 4321"), .transactions)
    }

    func testServiceHeaderMarketingIsPromotion() {
        XCTAssertEqual(cat("AX-AIRTEL-S", "Exclusive offer! Upgrade to 5G plan, click here"), .promotions)
    }

    func testDeliveryUpdateIsTransaction() {
        XCTAssertEqual(cat("BZ-DLHVRY-S", "Your package will be delivered today"), .transactions)
    }

    func testOldHeaderPromoByWords() {
        XCTAssertEqual(cat("VM-ZOMATO", "Hungry? Get 60% off with coupon YUM60"), .promotions)
    }

    func testFriendsCodeStaysPersonal() {
        XCTAssertEqual(cat("+919812345678", "My gate code is 4582"), .personal)
        XCTAssertEqual(cat("+919812345678", "Locker code is 1947, see you at 6"), .personal)
        XCTAssertEqual(cat("+919812345678", "4582 is your gate code"), .personal)
    }

    func testServiceOtpFromAPhoneNumberIsStillAnOtp() {
        XCTAssertEqual(cat("+919812345678", "482913 is your OTP for login. Do not share."), .otp)
        XCTAssertEqual(cat("+918000123456", "Your verification code is 7781"), .otp)
    }

    func testBankAlertWithClickFooterIsTransaction() {
        XCTAssertEqual(
            cat("AD-HDFCBK-S", "Rs.500.00 debited from A/c XX1234 on 05-12-26. Not you? Click https://hdfc.bank/x or call toll-free 18002586161"),
            .transactions
        )
    }

    func testOldHeaderBankAlertWithTollFreeIsTransaction() {
        XCTAssertEqual(cat("VM-SBIINB", "Rs 1,200 credited to your A/c X9012. Queries? Call toll free 1800 1234"), .transactions)
    }

    func testMovedFriendStillNotAnOtp() {
        let moved = CategoryOverride(.transactions)
        XCTAssertEqual(Classifier.classify("+919812345678", "My gate code is 4582", override: moved), .transactions)
        XCTAssertEqual(Classifier.classify("AX-HDFCBK-S", "482913 is your OTP for login", override: moved), .otp)
    }

    func testSbiAlertWithoutCurrencyAndClickIsTransaction() {
        XCTAssertEqual(cat("VM-SBIINB", "A/C X9012 debited by 349.00 on 04Dec26 trf to Swiggy. Not you? Click https://sbi.co.in/x"), .transactions)
    }

    func testPaidAlertWithClickFooterIsTransaction() {
        XCTAssertEqual(cat("AD-KOTAKB-S", "Rs.500 paid to Ramesh from Kotak A/c X1234. Click to dispute: https://kotak.com/x"), .transactions)
    }

    func testCashbackOfferIsStillPromotion() {
        XCTAssertEqual(cat("AX-PAYTMB-S", "Get Rs 100 cashback! Flat offer, Rs 100 will be credited on your first UPI payment. Click now"), .promotions)
    }

    func testPreApprovedLoanIsPromotion() {
        XCTAssertEqual(cat("AX-BAJAJF-S", "You have a pre-approved loan of Rs 5,00,000. Apply now"), .promotions)
    }

    func testOverrideBeatsRules() {
        let preApproved = "Your pre-approved credit card limit is ready, apply now"
        XCTAssertEqual(Classifier.classify("VM-HDFCBK", preApproved, override: nil), .promotions)
        XCTAssertEqual(Classifier.classify("VM-HDFCBK", preApproved, override: CategoryOverride(.transactions)), .transactions)
    }
}

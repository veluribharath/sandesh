import XCTest
@testable import SandeshKit

/// Which Apple Messages folder each kind of text lands in.
final class MessageSorterTests: XCTestCase {
    private func folder(_ from: String, _ body: String, _ settings: FilterSettings = FilterSettings()) -> MessageFolder {
        MessageSorter.decide(sender: from, body: body, settings: settings).folder
    }

    func testBankDebitGoesToFinance() {
        XCTAssertEqual(folder("AD-HDFCBK-S", "Rs.499.00 debited from a/c **1234 to VPA swiggy@icici. UPI Ref 4321"), .transactions(.finance))
    }

    func testOtpStaysInMainListByDefault() {
        let otp = "482913 is your OTP for login. Do not share."
        XCTAssertEqual(folder("AX-HDFCBK-T", otp), .unsorted)
        var s = FilterSettings()
        s.leaveCodesUnsorted = false
        XCTAssertEqual(folder("AX-HDFCBK-T", otp, s), .transactions(.others))
    }

    func testPersonLeftToIos() {
        XCTAssertEqual(folder("+919812345678", "Reached home, call me when free"), .iosDefault)
        XCTAssertEqual(folder("+919812345678", "My gate code is 4582"), .iosDefault)
    }

    func testPromotionsAndCoupons() {
        XCTAssertEqual(folder("VK-MYNTRA-P", "Big sale! Flat 50% off"), .promotions(.offers))
        XCTAssertEqual(folder("VM-ZOMATO", "Hungry? Get 60% off with coupon YUM60"), .promotions(.coupons))
        XCTAssertEqual(folder("VK-BRANDX-P", "New arrivals are here, visit our store this weekend"), .promotions(.others))
    }

    func testPromotionsOff() {
        var s = FilterSettings()
        s.sortPromotions = false
        XCTAssertEqual(folder("VK-MYNTRA-P", "Big sale! Flat 50% off", s), .iosDefault)
    }

    func testScamsGoToJunk() {
        let scam = "Dear Consumer, your electricity will be disconnected tonight. Call 9876543210"
        let d = MessageSorter.decide(sender: "+918765432109", body: scam)
        XCTAssertEqual(d.folder, .junk)
        XCTAssertEqual(d.reason, "Threatens to cut your electricity")
        var s = FilterSettings()
        s.junkScams = false
        XCTAssertEqual(folder("+918765432109", scam, s), .iosDefault)
    }

    func testSubFolders() {
        XCTAssertEqual(folder("BZ-DLHVRY-S", "Your package will be delivered today"), .transactions(.orders))
        XCTAssertEqual(folder("AX-AIRTEL-S", "Your recharge of Rs 299 is successful. Validity 28 days"), .transactions(.carrier))
        XCTAssertEqual(folder("VK-NDMAIN-G", "Heavy rain alert for Chennai today. Stay indoors."), .transactions(.weather))
        XCTAssertEqual(folder("VK-UIDAI-G", "Your Aadhaar has been updated successfully."), .transactions(.publicServices))
        XCTAssertEqual(folder("AX-APOLLO-S", "Your lab report is ready. Download from the Apollo app."), .transactions(.health))
        XCTAssertEqual(folder("AX-ICICIB-S", "Your credit card bill of Rs 5,400 is due on 12 Dec."), .transactions(.reminders))
        XCTAssertEqual(folder("AX-FLPKRT-S", "500 SuperCoins credited to your account."), .transactions(.rewards))
    }

    func testMoneyMovedIsFinanceFirst() {
        XCTAssertEqual(folder("AX-HDFCBK-S", "Rs 299.00 debited from A/c XX1234 via UPI for Jio Prepaid Recharge"), .transactions(.finance))
        XCTAssertEqual(folder("AD-ICICIB-S", "Rs 1,250.00 debited from A/c XX1234 at Apollo Pharmacy"), .transactions(.finance))
        XCTAssertEqual(folder("AX-AIRTEL-S", "Rs 500 debited from Airtel Payments Bank A/c XX1234 to swiggy@upi"), .transactions(.finance))
        XCTAssertEqual(folder("AX-JIOPAY-S", "Rs 500 debited from your JioPay wallet for a bill payment"), .transactions(.finance))
    }

    func testDoctorTitle() {
        XCTAssertEqual(folder("AX-CLINIX-S", "Your consultation with Dr. Sharma is confirmed for 5 PM"), .transactions(.health))
        XCTAssertEqual(folder("AX-CLINIX-S", "Dr Rao has shared your summary"), .transactions(.health))
    }

    func testCodeWordsThatArentCoupons() {
        XCTAssertEqual(folder("VK-EXSHOP-P", "Scan the QR code today for our weekend arrivals"), .promotions(.others))
        XCTAssertEqual(folder("VK-EXSHOP-P", "Dress code formal for the evening sale"), .promotions(.offers))
        XCTAssertEqual(folder("VK-EXSHOP-P", "New arrivals! Use code FLAT50 at checkout"), .promotions(.coupons))
        XCTAssertEqual(folder("VK-EXSHOP-P", "New arrivals in store. Questions? Call toll-free 1800 123 4567"), .promotions(.others))
    }

    func testRuleCanSayCodesArentCodes() {
        let sender = "AX-EXTRVL-S"
        let booking = "Your booking reference code is 884210"
        XCTAssertEqual(folder(sender, booking), .unsorted)

        var s = FilterSettings()
        s.setRule(.transactions, for: sender, wasCode: true)
        XCTAssertEqual(folder(sender, booking, s), .transactions(.others))
        // Clearing the rule forgets that too.
        s.setRule(nil, for: sender)
        XCTAssertTrue(s.notCodeSenders.isEmpty)
        XCTAssertEqual(folder(sender, booking, s), .unsorted)
    }

    func testJunkOnACodeDoesntHideCodesLater() {
        let sender = "VM-EXBANK-T"
        let otp = "482913 is your OTP for login. Do not share."
        var s = FilterSettings()
        s.setRule(.junk, for: sender, wasCode: true)
        XCTAssertTrue(s.notCodeSenders.isEmpty)
        XCTAssertEqual(folder(sender, otp, s), .junk)
        // Moving it out of Junk in Settings later still keeps real codes as codes.
        s.changeRule(key: SenderKey.of(sender), to: .transactions)
        XCTAssertEqual(folder(sender, otp, s), .unsorted)
    }

    func testChangingToJunkForgetsCodesChoice() {
        let sender = "AX-EXTRVL-S"
        var s = FilterSettings()
        s.setRule(.transactions, for: sender, wasCode: true)
        XCTAssertFalse(s.notCodeSenders.isEmpty)
        s.changeRule(key: SenderKey.of(sender), to: .junk)
        XCTAssertTrue(s.notCodeSenders.isEmpty)
    }

    func testDoctorsWithInitialsAndBankDr() {
        XCTAssertEqual(folder("AX-CLINIX-S", "Appointment with Dr. A. K. Sharma at 5 PM"), .transactions(.health))
        XCTAssertEqual(folder("AX-CLINIX-S", "Your visit with Dr. S. Rao is confirmed"), .transactions(.health))
        XCTAssertNotEqual(folder("AX-EXBANK-S", "A/c XX1234 Dr Alert: Rs 500"), .transactions(.health))
        XCTAssertNotEqual(folder("AX-EXBANK-S", "A/c XX1234 Dr Balance Rs 12,000"), .transactions(.health))
        XCTAssertNotEqual(folder("AX-EXBANK-S", "Card XX1234 Dr Declined"), .transactions(.health))
    }

    func testPinCodeIsntACoupon() {
        XCTAssertNotEqual(folder("VK-EXSHOP-P", "Visit our store at PIN code 560001 for weekend arrivals"), .promotions(.coupons))
    }

    func testNoRulesForListsOrNothing() {
        var s = FilterSettings()
        s.setRule(.junk, for: "AX-HDFCBK-S, +919812345678")
        s.setRule(.junk, for: "  ")
        XCTAssertTrue(s.rules.isEmpty)
        XCTAssertFalse(FilterSettings.canHaveRule("AX-HDFCBK-S, AX-ICICIB-S"))
        XCTAssertNil(s.rule(for: ""))
    }

    func testSenderRules() {
        var s = FilterSettings()
        s.rules[SenderKey.of("VM-HDFCBK")] = .transactions
        XCTAssertEqual(folder("AX-HDFCBK-S", "Your pre-approved credit card limit is ready, apply now", s), .transactions(.others))
        // Codes from that sender still stay easy to see.
        XCTAssertEqual(folder("AX-HDFCBK-S", "482913 is your OTP for login. Do not share.", s), .unsorted)

        s.rules[SenderKey.of("+919000000000")] = .junk
        XCTAssertEqual(folder("+91 90000 00000", "Hello", s), .junk)
    }

    func testMissingSenderOrBody() {
        XCTAssertEqual(MessageSorter.decide(sender: nil, body: nil).folder, .iosDefault)
    }

    func testSettingsSurviveOldSaves() throws {
        let old = Data(#"{"junkScams":false,"otpsInMainList":false}"#.utf8)
        let s = try JSONDecoder().decode(FilterSettings.self, from: old)
        XCTAssertFalse(s.junkScams)
        XCTAssertFalse(s.leaveCodesUnsorted)
        XCTAssertTrue(s.rules.isEmpty)
        XCTAssertTrue(s.notCodeSenders.isEmpty)
    }

    func testFolderTitles() {
        XCTAssertEqual(MessageFolder.transactions(.finance).title, "Transactions › Finance")
        XCTAssertEqual(MessageFolder.promotions(.others).title, "Promotions")
        XCTAssertEqual(MessageFolder.unsorted.title, "Not sorted")
    }
}

final class SettingsStorageTests: XCTestCase {
    func testRoundTrip() throws {
        let suite = "SandeshKitTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let storage = SettingsStorage(defaults: defaults)

        XCTAssertEqual(storage.load(), FilterSettings())
        var s = FilterSettings()
        s.junkScams = false
        s.rules[SenderKey.of("AX-HDFCBK-S")] = .transactions
        storage.save(s)
        XCTAssertEqual(storage.load(), s)
    }
}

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
        XCTAssertEqual(folder("AX-HDFCBK-T", otp), .mainList)
        var s = FilterSettings()
        s.otpsInMainList = false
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

    func testSenderRules() {
        var s = FilterSettings()
        s.rules[SenderKey.of("VM-HDFCBK")] = .transactions
        XCTAssertEqual(folder("AX-HDFCBK-S", "Your pre-approved credit card limit is ready, apply now", s), .transactions(.others))
        // Codes from that sender still stay easy to see.
        XCTAssertEqual(folder("AX-HDFCBK-S", "482913 is your OTP for login. Do not share.", s), .mainList)

        s.rules[SenderKey.of("+919000000000")] = .junk
        XCTAssertEqual(folder("+91 90000 00000", "Hello", s), .junk)
    }

    func testMissingSenderOrBody() {
        XCTAssertEqual(MessageSorter.decide(sender: nil, body: nil).folder, .iosDefault)
    }

    func testSettingsSurviveOldSaves() throws {
        let old = Data(#"{"junkScams":false}"#.utf8)
        let s = try JSONDecoder().decode(FilterSettings.self, from: old)
        XCTAssertFalse(s.junkScams)
        XCTAssertTrue(s.otpsInMainList)
        XCTAssertTrue(s.rules.isEmpty)
    }

    func testFolderTitles() {
        XCTAssertEqual(MessageFolder.transactions(.finance).title, "Transactions › Finance")
        XCTAssertEqual(MessageFolder.promotions(.others).title, "Promotions")
        XCTAssertEqual(MessageFolder.mainList.title, "Not sorted")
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

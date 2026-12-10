import Foundation
import XCTest
@testable import SandeshKit

/// The cases in test-vectors/sorting.tsv, which the Android tests (core/) also run.
final class SharedVectorsTests: XCTestCase {
    func testEveryCaseSortsTheSameAsOnAndroid() throws {
        // ios/SandeshKit/Tests/SandeshKitTests/this file → repo root.
        let root = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent()
        let text = try String(contentsOf: root.appendingPathComponent("test-vectors/sorting.tsv"), encoding: .utf8)
        let rows = text.split(whereSeparator: \.isNewline)
            .filter { !$0.isEmpty && !$0.hasPrefix("#") }
            .map { $0.split(separator: "\t", omittingEmptySubsequences: false).map(String.init) }
        XCTAssertGreaterThan(rows.count, 20)

        let categories: [String: SmsCategory] = [
            "PERSONAL": .personal, "TRANSACTIONS": .transactions, "OTP": .otp, "PROMOTIONS": .promotions,
        ]
        for row in rows {
            XCTAssertEqual(row.count, 4, row.joined(separator: " | "))
            let (sender, body, category, spam) = (row[0], row[1], row[2], row[3])
            if category != "-" {
                XCTAssertEqual(Classifier.classify(sender, body), try XCTUnwrap(categories[category]), body)
            }
            if spam != "-" {
                XCTAssertEqual(SpamDetector.check(sender, body) != nil, spam == "yes", body)
            }
        }
    }
}

import Foundation

/// The four kinds of message Sandesh sorts into, as in the Android app's inbox tabs.
public enum SmsCategory: String, CaseIterable, Codable, Identifiable {
    case personal, transactions, otp, promotions

    public var id: String { rawValue }

    /// The Android app's tab name.
    public var label: String {
        switch self {
        case .personal: return "Personal"
        case .transactions: return "Bank"
        case .otp: return "OTPs"
        case .promotions: return "Deals"
        }
    }
}

/// The user's own choice for one sender, which beats the rules. Port of `CategoryOverride`.
///
/// `keepOtps`: new messages that look like codes still count as OTPs, so putting a bank into
/// Transactions doesn't hide its codes.
public struct CategoryOverride: Equatable, Codable {
    public var category: SmsCategory
    public var keepOtps: Bool

    public init(_ category: SmsCategory, keepOtps: Bool = true) {
        self.category = category
        self.keepOtps = keepOtps
    }
}

/// Sorts an SMS using simple rules that run on the phone. Port of `core/Classifier.kt`.
///
/// Order matters:
///  1. OTPs first, whoever sent them (banks sometimes send OTPs from -T or -S headers).
///     From a phone number it takes a word only services use ("OTP", "verification code"),
///     so a friend's "my gate code is 4582" stays Personal.
///  2. Real people (phone numbers) are Personal.
///  3. Business headers: the TRAI suffix decides most cases (-P is always a promotion).
///  4. Headers without a suffix: look at the words in the message.
public enum Classifier {
    static let money = Pattern(
        #"(rs\.?|inr|₹)\s?[\d,]+(\.\d+)?|\b(debited|credited|spent|withdrawn|txn|transaction|upi|a/c|acct|avl bal|available balance|emi|bill|due|statement|refund|payment|paid|received)\b"#
    )
    static let promo = Pattern(
        // "toll-free" is a helpline in a bank alert, not an offer.
        #"\b(offer|sale|discount|% ?off|flat \d+|deal|coupon|voucher|win|winner|(?<!toll[- ])free|hurry|limited time|shop now|buy now|click|t&c|apply now|pre-?approved|upgrade|exclusive)\b"#
    )

    // Money that has actually moved. A real alert wins over footer words like "Not you? Click
    // here" unless it also pushes a sale or a loan.
    static let amount = Pattern(#"(rs\.?|inr|₹)\s?[\d,]+(\.\d+)?"#)
    static let moneyMoved = Pattern(#"\b(debited|credited|withdrawn|spent|paid|deducted|charged|refunded)\b"#)
    // SBI-style alerts with no currency sign: "A/C X9012 debited by 349.00".
    static let verbAmount = Pattern(#"\b(?:debited|credited)\s+(?:by|for|with)\s+\d[\d,]*(?:\.\d{1,2})?"#)
    static let notMovedYet = Pattern(#"\bwill be (debited|credited)\b|\bget (rs\.?|inr|₹)"#)
    static let hardPromo = Pattern(
        #"\b(sale|% ?off|flat \d+|shop now|buy now|apply now|pre-?approved|loan offer|limited time|hurry|offer)\b"#
    )

    /// Like `classify(_:_:)`, but the user's choice for this sender wins over the rules.
    public static func classify(_ address: String, _ body: String, override choice: CategoryOverride?) -> SmsCategory {
        guard let choice else { return classify(address, body) }
        if choice.keepOtps && looksLikeOtp(SenderParser.parse(address), body) { return .otp }
        return choice.category
    }

    public static func classify(_ address: String, _ body: String) -> SmsCategory {
        let sender = SenderParser.parse(address)
        if looksLikeOtp(sender, body) { return .otp }

        switch sender {
        case .person:
            return .personal
        case let .business(_, type):
            switch type {
            case .promotional: return .promotions
            case .transactional, .government: return .transactions
            // Service messages are mostly updates (deliveries, bills), but some brands also use
            // them for "service-implicit" marketing.
            case .service, nil: return byContent(body, default: .transactions)
            }
        case .unknown:
            return byContent(body, default: .personal)
        }
    }

    /// Whether money has actually moved: "Rs 500 debited", not "Rs 100 will be credited".
    static func moneyHasMoved(_ body: String) -> Bool {
        (amount.occurs(in: body) && moneyMoved.occurs(in: body) || verbAmount.occurs(in: body))
            && !notMovedYet.occurs(in: body)
    }

    /// From a phone number (most likely a person) only service-style code words count.
    private static func looksLikeOtp(_ sender: Sender, _ body: String) -> Bool {
        sender.isPerson ? OtpExtractor.looksLikeOtpFromPerson(body) : OtpExtractor.looksLikeOtp(body)
    }

    private static func byContent(_ body: String, default fallback: SmsCategory) -> SmsCategory {
        let isMoney = money.occurs(in: body)
        let isPromo = promo.occurs(in: body)
        if moneyHasMoved(body) && !hardPromo.occurs(in: body) { return .transactions }
        if isMoney && !isPromo { return .transactions }
        if isPromo { return .promotions }
        return fallback
    }
}

import Foundation

/// Where Apple Messages should put a text from an unknown sender. Mirrors iOS's
/// `ILMessageFilterAction` and `ILMessageFilterSubAction`, without importing IdentityLookup, so
/// the rules can be tested anywhere. The filter extension turns these into the real values.
public enum MessageFolder: Equatable {
    /// Not sorted by Sandesh (`.allow`). It shows wherever iOS puts unknown senders: the main
    /// list, or Unknown Senders when "Screen Unknown Senders" is on.
    case unsorted
    /// Let iOS decide (with "Screen Unknown Senders" on, it goes to Unknown Senders).
    case iosDefault
    case transactions(TransactionKind)
    case promotions(PromotionKind)
    case junk

    /// How the folder reads in Messages: "Transactions › Finance".
    public var title: String {
        switch self {
        case .unsorted: return "Not sorted"
        case .iosDefault: return "Unknown Senders"
        case let .transactions(kind): return kind == .others ? "Transactions" : "Transactions › \(kind.title)"
        case let .promotions(kind): return kind == .others ? "Promotions" : "Promotions › \(kind.title)"
        case .junk: return "Junk"
        }
    }
}

/// iOS's Transactions sub-folders (`ILMessageFilterSubAction.transactional…`).
public enum TransactionKind: String, CaseIterable {
    case others, finance, orders, reminders, health, weather, carrier, rewards, publicServices

    public var title: String {
        switch self {
        case .others: return "Others"
        case .finance: return "Finance"
        case .orders: return "Orders"
        case .reminders: return "Reminders"
        case .health: return "Health"
        case .weather: return "Weather"
        case .carrier: return "Carrier"
        case .rewards: return "Rewards"
        case .publicServices: return "Public Services"
        }
    }
}

/// iOS's Promotions sub-folders (`ILMessageFilterSubAction.promotional…`).
public enum PromotionKind: String, CaseIterable {
    case others, offers, coupons

    public var title: String {
        switch self {
        case .others: return "Others"
        case .offers: return "Offers"
        case .coupons: return "Coupons"
        }
    }
}

/// The user's choices, shared between the app and the filter through an App Group.
public struct FilterSettings: Codable, Equatable {
    /// Leave codes unsorted, where iOS shows unknown senders. Off: Transactions.
    public var leaveCodesUnsorted = true
    /// Send scam texts (fake KYC, electricity cuts, prizes) to Junk.
    public var junkScams = true
    /// Put offers and ads in Promotions. Off: leave them to iOS.
    public var sortPromotions = true
    /// Per-sender rules, keyed by `SenderKey`.
    public var rules: [String: SenderRule] = [:]
    /// Senders (by `SenderKey`) whose "codes" aren't codes: the user moved them out of codes, so
    /// their rule wins even when a message looks like an OTP. Like Android's `keepOtps = false`.
    public var notCodeSenders: Set<String> = []

    public init() {}

    enum CodingKeys: String, CodingKey {
        // Saved under its first name, so earlier installs keep their choice.
        case leaveCodesUnsorted = "otpsInMainList"
        case junkScams, sortPromotions, rules, notCodeSenders
    }

    // Read field by field, so settings saved by an older version keep working.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        leaveCodesUnsorted = try c.decodeIfPresent(Bool.self, forKey: .leaveCodesUnsorted) ?? true
        junkScams = try c.decodeIfPresent(Bool.self, forKey: .junkScams) ?? true
        sortPromotions = try c.decodeIfPresent(Bool.self, forKey: .sortPromotions) ?? true
        rules = try c.decodeIfPresent([String: SenderRule].self, forKey: .rules) ?? [:]
        notCodeSenders = try c.decodeIfPresent(Set<String>.self, forKey: .notCodeSenders) ?? []
    }

    public func rule(for sender: String) -> SenderRule? {
        let key = SenderKey.of(sender)
        return key.isEmpty ? nil : rules[key]
    }

    /// Whether a rule can be made for `sender`: one sender, not a list.
    public static func canHaveRule(_ sender: String) -> Bool {
        let key = SenderKey.of(sender)
        return !key.isEmpty && !key.contains(",")
    }

    /// Sets (or clears, with nil) the rule for everything from `sender`. `wasCode`: the message it
    /// was made from counted as a code, so the user is saying this sender's "codes" aren't codes.
    public mutating func setRule(_ rule: SenderRule?, for sender: String, wasCode: Bool = false) {
        guard Self.canHaveRule(sender) else { return }
        let key = SenderKey.of(sender)
        rules[key] = rule
        // Junk already ignores codes, and a cleared rule forgets the choice.
        if let rule, rule != .junk, wasCode {
            notCodeSenders.insert(key)
        } else if rule == nil || rule == .junk {
            notCodeSenders.remove(key)
        }
    }

    /// Changes the rule saved under `key` (from Settings). Keeps whether its codes count, except
    /// that Junk clears it, so leaving Junk later doesn't quietly hide real codes.
    public mutating func changeRule(key: String, to rule: SenderRule) {
        rules[key] = rule
        if rule == .junk { notCodeSenders.remove(key) }
    }

    /// Removes the rule saved under `key`.
    public mutating func removeRule(key: String) {
        rules[key] = nil
        notCodeSenders.remove(key)
    }
}

/// What the user chose for one sender.
public enum SenderRule: String, Codable, CaseIterable, Identifiable {
    case personal, transactions, promotions, junk

    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .personal: return "Leave to iOS"
        case .transactions: return "Transactions"
        case .promotions: return "Promotions"
        case .junk: return "Junk"
        }
    }

    /// As an Android-style override. Codes from the sender still count as codes unless
    /// `keepCodes` is false; Junk has no override (it's decided first).
    func asOverride(keepCodes: Bool) -> CategoryOverride? {
        switch self {
        case .personal: return CategoryOverride(.personal, keepOtps: keepCodes)
        case .transactions: return CategoryOverride(.transactions, keepOtps: keepCodes)
        case .promotions: return CategoryOverride(.promotions, keepOtps: keepCodes)
        case .junk: return nil
        }
    }
}

/// The answer for one message, with the reason in plain words for the app's tester.
public struct FilterDecision: Equatable {
    public let folder: MessageFolder
    public let category: SmsCategory?
    public let reason: String
}

/// Decides the Messages folder for a text from an unknown sender. Everything happens here, on the
/// phone: no network, no logs, nothing stored.
public enum MessageSorter {
    public static func decide(sender: String?, body: String?, settings: FilterSettings = FilterSettings()) -> FilterDecision {
        let sender = sender ?? ""
        let body = body ?? ""

        let rule = settings.rule(for: sender)
        if rule == .junk {
            return FilterDecision(folder: .junk, category: nil, reason: "You chose Junk for this sender")
        }
        if rule == nil, settings.junkScams, let spam = SpamDetector.check(sender, body) {
            return FilterDecision(folder: .junk, category: nil, reason: spam.reason)
        }

        let keepCodes = !settings.notCodeSenders.contains(SenderKey.of(sender))
        let category = Classifier.classify(sender, body, override: rule?.asOverride(keepCodes: keepCodes))
        let yours = rule != nil && category != .otp
        switch category {
        case .otp:
            return FilterDecision(
                folder: settings.leaveCodesUnsorted ? .unsorted : .transactions(.others),
                category: .otp,
                reason: "Looks like a one-time code. iOS offers to fill it in for you."
            )
        case .personal:
            return FilterDecision(
                folder: .iosDefault, category: .personal,
                reason: yours ? "You chose to leave this sender to iOS" : personalReason(sender)
            )
        case .transactions:
            let kind = transactionKind(sender, body)
            return FilterDecision(
                folder: .transactions(kind), category: .transactions,
                reason: yours ? "You chose Transactions for this sender" : transactionReason(sender, kind)
            )
        case .promotions:
            if !settings.sortPromotions && !yours {
                return FilterDecision(folder: .iosDefault, category: .promotions, reason: "An offer or ad. Sorting promotions is off in Settings.")
            }
            return FilterDecision(
                folder: .promotions(promotionKind(body)), category: .promotions,
                reason: yours ? "You chose Promotions for this sender" : promotionReason(sender)
            )
        }
    }

    // MARK: Sub-folders

    private static let carriers: Set<String> = ["AIRTEL", "AIRTLP", "JIOINF", "JIOPAY", "JIONET", "MYJIO", "VFVIND", "VICARE", "VIINFO", "BSNLIN", "BSNLSM", "MTNLIN"]
    private static let carrierWords = Pattern(#"\b(recharge|data pack|data balance|daily data|validity|prepaid|postpaid|talktime|roaming|sim card|mobile number portability|\d+(\.\d+)? ?gb (?:data|used|left))\b"#)
    private static let weatherWords = Pattern(#"\b(weather|rainfall|heavy rain|thunderstorm|cyclone|heatwave|heat wave|imd|cold wave|flood alert)\b"#)
    private static let healthWords = Pattern(#"\b(pharmacy|prescription|medicine|lab report|test report|diagnostic|doctor|hospital|clinic|vaccin\w*|health ?check|blood test|appointment with dr)\b"#)
    // "Dr. Sharma", "Dr. A. K. Sharma", "Dr Rao": case-sensitive, and without the dot the next word
    // mustn't be a bank's ("Dr Alert", "Dr Balance": Dr there means debit).
    private static let doctorTitle = Pattern(
        #"\bDr\. ?(?:[A-Z]\. ?)*[A-Z][a-z]+|\bDr (?!(?:Alert|Balance|Bal|Card|Declined|From|To|Amt|Amount|Txn|Transaction|Debit|Ac|Acct|Account)\b)[A-Z][a-z]+"#,
        ignoreCase: false
    )
    private static let healthSenders: Set<String> = ["APOLLO", "PRACTO", "PHARME", "NETMDS", "TATA1MG", "MEDPLS", "THYRCR", "DRLAL"]
    private static let orderWords = Pattern(#"\b(order|ordered|shipped|dispatched|out for delivery|delivered|delivery|package|parcel|courier|awb|tracking|consignment)\b"#)
    private static let reminderWords = Pattern(#"\b(due|reminder|remind|renew\w*|expir\w*|appointment|scheduled|last date|pay by|overdue|booking confirmed|pnr|boarding)\b"#)
    private static let rewardWords = Pattern(#"\b(reward points?|points? (?:credited|earned|balance)|cashback (?:credited|earned|received)|loyalty|supercoins|neucoins)\b"#)
    private static let couponWords = Pattern(#"\b(coupon|voucher|promo ?code|use code|apply code)\b"#)
    // "code FLAT50": capitals and digits with at least one letter ("QR code today" and
    // "PIN code 560001" aren't coupons).
    private static let couponCode = Pattern(#"\b(?i:code):? ?(?=[A-Z0-9]*[A-Z])[A-Z0-9]{4,}\b"#, ignoreCase: false)
    private static let offerWords = Pattern(#"\b(offer|sale|discount|% ?off|flat \d+|deal|cashback|(?<!toll[- ])free)\b"#)

    static func transactionKind(_ sender: String, _ body: String) -> TransactionKind {
        let parsed = SenderParser.parse(sender)
        var entity = ""
        if case let .business(e, type) = parsed {
            entity = e
            if type == .government { return weatherWords.occurs(in: body) ? .weather : .publicServices }
        }
        // Money that moved is Finance first, even when it paid for a recharge or a pharmacy, or
        // came through Airtel Payments Bank or JioPay.
        if Classifier.moneyHasMoved(body) { return .finance }
        if carriers.contains(entity) || carrierWords.occurs(in: body) { return .carrier }
        if weatherWords.occurs(in: body) { return .weather }
        if healthSenders.contains(entity) || healthWords.occurs(in: body) || doctorTitle.occurs(in: body) { return .health }
        if orderWords.occurs(in: body) { return .orders }
        if rewardWords.occurs(in: body) { return .rewards }
        if reminderWords.occurs(in: body) { return .reminders }
        if Classifier.money.occurs(in: body) { return .finance }
        return .others
    }

    static func promotionKind(_ body: String) -> PromotionKind {
        if couponWords.occurs(in: body) || couponCode.occurs(in: body) { return .coupons }
        if offerWords.occurs(in: body) { return .offers }
        return .others
    }

    // MARK: Reasons

    private static func personalReason(_ sender: String) -> String {
        switch SenderParser.parse(sender) {
        case .person: return "From a phone number, so probably a person"
        default: return "Doesn't look like a bank alert, code or offer"
        }
    }

    private static func transactionReason(_ sender: String, _ kind: TransactionKind) -> String {
        let what: String
        switch kind {
        case .finance: what = "money moving or a bank update"
        case .orders: what = "an order or delivery update"
        case .reminders: what = "a bill, booking or renewal reminder"
        case .health: what = "a health or pharmacy update"
        case .weather: what = "a weather alert"
        case .carrier: what = "a message from your mobile operator"
        case .rewards: what = "points or cashback"
        case .publicServices: what = "a government message"
        case .others: what = "an update from a business"
        }
        if case let .business(entity, type) = SenderParser.parse(sender) {
            let name = SenderNames.friendly(entity)
            switch type {
            case .transactional: return "\(name) sent it as a transactional SMS (-T): \(what)"
            case .government: return "\(name) is a government sender (-G): \(what)"
            default: return "From \(name): \(what)"
            }
        }
        return "Looks like \(what)"
    }

    private static func promotionReason(_ sender: String) -> String {
        if case let .business(entity, type) = SenderParser.parse(sender) {
            let name = SenderNames.friendly(entity)
            return type == .promotional
                ? "\(name) sent it as a promotional SMS (-P)"
                : "From \(name), and it reads like an offer or ad"
        }
        return "Reads like an offer or ad"
    }
}

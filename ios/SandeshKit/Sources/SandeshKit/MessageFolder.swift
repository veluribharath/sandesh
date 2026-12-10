import Foundation

/// Where Apple Messages should put a text from an unknown sender. Mirrors iOS's
/// `ILMessageFilterAction` and `ILMessageFilterSubAction`, without importing IdentityLookup, so
/// the rules can be tested anywhere. The filter extension turns these into the real values.
public enum MessageFolder: Equatable {
    /// Not sorted by Sandesh (`.allow`). It shows wherever iOS puts unknown senders: the main
    /// list, or Unknown Senders when "Screen Unknown Senders" is on.
    case mainList
    /// Let iOS decide (with "Screen Unknown Senders" on, it goes to Unknown Senders).
    case iosDefault
    case transactions(TransactionKind)
    case promotions(PromotionKind)
    case junk

    /// How the folder reads in Messages: "Transactions › Finance".
    public var title: String {
        switch self {
        case .mainList: return "Not sorted"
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
    public var otpsInMainList = true
    /// Send scam texts (fake KYC, electricity cuts, prizes) to Junk.
    public var junkScams = true
    /// Put offers and ads in Promotions. Off: leave them to iOS.
    public var sortPromotions = true
    /// Per-sender rules, keyed by `SenderKey`.
    public var rules: [String: SenderRule] = [:]

    public init() {}

    // Read field by field, so settings saved by an older version keep working.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        otpsInMainList = try c.decodeIfPresent(Bool.self, forKey: .otpsInMainList) ?? true
        junkScams = try c.decodeIfPresent(Bool.self, forKey: .junkScams) ?? true
        sortPromotions = try c.decodeIfPresent(Bool.self, forKey: .sortPromotions) ?? true
        rules = try c.decodeIfPresent([String: SenderRule].self, forKey: .rules) ?? [:]
    }

    public func rule(for sender: String) -> SenderRule? { rules[SenderKey.of(sender)] }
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

    /// As an Android-style override. Codes from the sender still count as codes, except in Junk.
    var asOverride: CategoryOverride? {
        switch self {
        case .personal: return CategoryOverride(.personal)
        case .transactions: return CategoryOverride(.transactions)
        case .promotions: return CategoryOverride(.promotions)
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

        let category = Classifier.classify(sender, body, override: rule?.asOverride)
        let yours = rule != nil && category != .otp
        switch category {
        case .otp:
            return FilterDecision(
                folder: settings.otpsInMainList ? .mainList : .transactions(.others),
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
    private static let healthWords = Pattern(#"\b(pharmacy|prescription|medicine|lab report|test report|diagnostic|doctor|dr\.|hospital|clinic|vaccin\w*|health ?check|blood test|appointment with dr)\b"#)
    private static let healthSenders: Set<String> = ["APOLLO", "PRACTO", "PHARME", "NETMDS", "TATA1MG", "MEDPLS", "THYRCR", "DRLAL"]
    private static let orderWords = Pattern(#"\b(order|ordered|shipped|dispatched|out for delivery|delivered|delivery|package|parcel|courier|awb|tracking|consignment)\b"#)
    private static let reminderWords = Pattern(#"\b(due|reminder|remind|renew\w*|expir\w*|appointment|scheduled|last date|pay by|overdue|booking confirmed|pnr|boarding)\b"#)
    private static let rewardWords = Pattern(#"\b(reward points?|points? (?:credited|earned|balance)|cashback (?:credited|earned|received)|loyalty|supercoins|neucoins)\b"#)
    private static let couponWords = Pattern(#"\b(coupon|voucher|promo ?code|use code|apply code|code [A-Z0-9]{4,})\b"#)
    private static let offerWords = Pattern(#"\b(offer|sale|discount|% ?off|flat \d+|deal|cashback|free)\b"#)

    static func transactionKind(_ sender: String, _ body: String) -> TransactionKind {
        let parsed = SenderParser.parse(sender)
        var entity = ""
        if case let .business(e, type) = parsed {
            entity = e
            if type == .government { return weatherWords.occurs(in: body) ? .weather : .publicServices }
        }
        if carriers.contains(entity) || carrierWords.occurs(in: body) { return .carrier }
        if weatherWords.occurs(in: body) { return .weather }
        if healthSenders.contains(entity) || healthWords.occurs(in: body) { return .health }
        if Classifier.moneyHasMoved(body) { return .finance }
        if orderWords.occurs(in: body) { return .orders }
        if rewardWords.occurs(in: body) { return .rewards }
        if reminderWords.occurs(in: body) { return .reminders }
        if Classifier.money.occurs(in: body) { return .finance }
        return .others
    }

    static func promotionKind(_ body: String) -> PromotionKind {
        if couponWords.occurs(in: body) { return .coupons }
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

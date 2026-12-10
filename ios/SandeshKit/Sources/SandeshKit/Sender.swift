import Foundation

/// What we can tell about who sent an SMS, just from the sender field.
///
/// In India, businesses must send SMS through registered DLT "headers" such as `AX-HDFCBK-S`:
///   - `AX`      two letters for the telecom operator and circle (ignored)
///   - `HDFCBK`  the registered sender name (the "entity")
///   - `S`       TRAI message-type suffix: P = promotional, S = service,
///               T = transactional, G = government
/// Older headers have no suffix (`VM-HDFCBK`), and real people show up as phone numbers.
///
/// Port of `core/Sender.kt` in the Android app.
public enum Sender: Equatable {
    /// A phone number, so very likely a real person.
    case person(number: String)
    /// A DLT business header. `type` is nil when the header has no suffix.
    case business(entity: String, type: MessageType?)
    /// Anything else (short codes, emails, odd formats).
    case unknown(raw: String)

    public var isPerson: Bool { if case .person = self { return true } else { return false } }
    public var isBusiness: Bool { if case .business = self { return true } else { return false } }
}

public enum MessageType: Equatable {
    case promotional, service, transactional, government
}

public enum SenderParser {
    private static let dltHeader = Pattern(#"^[A-Z]{2}-([A-Z0-9]{3,9})(?:-([PSTG]))?$"#, ignoreCase: false)
    private static let bareEntity = Pattern(#"^[A-Z][A-Z0-9]{3,8}$"#, ignoreCase: false)
    // Also "+1 (555) 123-4567", "98765.43210" and non-breaking spaces, as iPhones show or paste them.
    private static let phone = Pattern(#"^\+?\(?[0-9][0-9 \-().\u00A0]{7,20}$"#, ignoreCase: false)

    public static func parse(_ address: String) -> Sender {
        let raw = address.trimmingCharacters(in: .whitespacesAndNewlines)
        let upper = raw.uppercased()

        if let m = dltHeader.matchEntire(upper) {
            let type: MessageType?
            switch m.groups[2] {
            case "P": type = .promotional
            case "S": type = .service
            case "T": type = .transactional
            case "G": type = .government
            default: type = nil
            }
            return .business(entity: m.groups[1], type: type)
        }
        if phone.matchesWhole(raw) {
            let digits = raw.filter(\.isASCIIDigit)
            // 5–6 digit short codes are businesses, not people.
            return (10...15).contains(digits.count) ? .person(number: raw) : .unknown(raw: raw)
        }
        // Some phones strip the operator prefix and show only "HDFCBK".
        if bareEntity.matchesWhole(upper) { return .business(entity: upper, type: nil) }
        return .unknown(raw: raw)
    }
}

extension Character {
    var isASCIIDigit: Bool { ("0"..."9").contains(self) }
}

/// One stable name per sender, so a rule made for one message also covers that sender's
/// future messages. Port of `SenderKey` in `core/CategoryOverride.kt`.
///
///  - Business headers keep only the entity: `AX-HDFCBK-S` and `VM-HDFCBK-T` are the same bank.
///  - Phone numbers keep their last 10 digits, so `+91 98765 43210` and `9876543210` match.
public enum SenderKey {
    public static func of(_ address: String) -> String {
        let parts = address.split(separator: ",")
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
            .map(one)
        return Array(Set(parts)).sorted().joined(separator: ",")
    }

    private static func one(_ address: String) -> String {
        switch SenderParser.parse(address) {
        case let .business(entity, _): return "biz:\(entity)"
        case let .person(number): return "tel:\(String(number.filter(\.isASCIIDigit).suffix(10)))"
        case let .unknown(raw): return "raw:\(raw.lowercased().filter { !$0.isWhitespace && $0 != "-" })"
        }
    }

    /// The header behind a business key ("HDFCBK"), to tell apart senders with the same name.
    public static func header(_ key: String) -> String? {
        key.hasPrefix("biz:") ? String(key.dropFirst(4)) : nil
    }

    /// How a key reads to a person: "HDFC Bank", "98765 43210".
    public static func label(_ key: String) -> String {
        if key.hasPrefix("biz:") { return SenderNames.friendly(String(key.dropFirst(4))) }
        if key.hasPrefix("tel:") {
            let d = String(key.dropFirst(4))
            return d.count == 10 ? "\(d.prefix(5)) \(d.suffix(5))" : d
        }
        if key.hasPrefix("raw:") { return String(key.dropFirst(4)) }
        return key
    }
}

/// Friendly names for common Indian SMS sender headers: "HDFCBK" reads as "HDFC Bank".
/// Port of `core/SenderNames.kt`.
public enum SenderNames {
    private static let names: [String: String] = [
        "HDFCBK": "HDFC Bank", "HDFCBN": "HDFC Bank", "HDFCCC": "HDFC Bank Card",
        "ICICIB": "ICICI Bank", "ICICIT": "ICICI Bank", "ICICIC": "ICICI Bank Card",
        "SBIINB": "SBI", "SBIUPI": "SBI UPI", "SBIN": "SBI", "SBMSMS": "SBI", "CBSSBI": "SBI",
        "SBIPSG": "SBI", "ATMSBI": "SBI ATM", "SBICRD": "SBI Card", "SBIATM": "SBI ATM",
        "AXISBK": "Axis Bank", "AXISBN": "Axis Bank", "KOTAKB": "Kotak Bank", "KOTAKM": "Kotak Bank",
        "PNBSMS": "PNB", "BOIIND": "Bank of India", "BOBTXN": "Bank of Baroda", "BOBSMS": "Bank of Baroda",
        "CANBNK": "Canara Bank", "UNIONB": "Union Bank", "IDFCFB": "IDFC First Bank", "YESBNK": "Yes Bank",
        "INDUSB": "IndusInd Bank", "FEDBNK": "Federal Bank", "AUBANK": "AU Bank", "IOBCHN": "Indian Overseas Bank",
        "CENTBK": "Central Bank", "UCOBNK": "UCO Bank", "SCBANK": "Standard Chartered", "HSBCIN": "HSBC",
        "AMEXIN": "American Express", "PAYTMB": "Paytm", "PHONPE": "PhonePe", "GPAY": "Google Pay",
        "AMAZON": "Amazon", "AMAZNP": "Amazon Pay", "FLPKRT": "Flipkart", "MYNTRA": "Myntra",
        "SWIGGY": "Swiggy", "ZOMATO": "Zomato", "JIOINF": "Jio", "JIOPAY": "Jio", "AIRTEL": "Airtel",
        "VFVIND": "Vi", "VICARE": "Vi", "BSNLIN": "BSNL", "IRCTCI": "IRCTC", "UIDAI": "Aadhaar (UIDAI)",
        "EPFOHO": "EPFO", "LICIND": "LIC", "APOLLO": "Apollo", "OLACAB": "Ola", "UBERIN": "Uber",
    ]

    public static func friendly(_ entity: String) -> String { names[entity.uppercased()] ?? entity }
}

import Foundation

/// Why a message looks like a scam, in words an older reader understands.
public struct SpamVerdict: Equatable {
    public let reason: String
}

/// Spots the common Indian SMS scams with plain text rules on the phone: fake KYC / account-block
/// warnings, electricity-cut threats, prize and lottery wins, easy-money job offers and instant
/// loan apps. Each needs a hook (a link or a phone number to call) to count.
///
/// Registered business headers (AX-HDFCBK-S) are trusted much more than phone numbers, because
/// real banks also say "update your KYC". From those, only dangerous links or prize claims count.
/// Government (-G) headers and real OTPs are never flagged. Port of `core/SpamDetector.kt`.
public enum SpamDetector {
    private static let link = Pattern(#"(https?://|www\.)\S+|\b[a-z0-9-]{2,}\.(?:com|in|net|org|xyz|top|click|link|info|live|online|site|club|buzz|icu|cfd|sbs|shop|vip|me|ly|gy|co|cc|io)(?:/\S*)?\b"#)
    private static let shortener = Pattern(#"\b(bit\.ly|tinyurl\.com|cutt\.ly|rb\.gy|t\.ly|is\.gd|shorturl\.at|tiny\.cc|ow\.ly|goo\.gl|rebrand\.ly|s\.id|v\.gd|u\.to|t\.co)\b"#)
    private static let riskyLink = Pattern(
        #"https?://\d{1,3}(?:\.\d{1,3}){3}|\.apk\b|\b[a-z0-9-]+\.(?:xyz|top|click|buzz|icu|cfd|sbs|vip|rest|monster|cyou|lat|quest|bond|loan|work)\b"#
    )
    private static let chatLink = Pattern(#"\b(wa\.me|chat\.whatsapp\.com|t\.me|telegram\.me)\b"#)
    private static let phoneToCall = Pattern(#"(?:call|contact|whatsapp|ring|dial)\D{0,25}(?:\+?91[\s-]?)?[6-9]\d{4}[\s-]?\d{5}\b"#)

    private static let kycThreat = Pattern(
        #"\b(?:kyc|pan(?:\s*card)?|aadhaa?r)\b.{0,50}\b(?:updat|expir|block|suspend|deactivat|verif|link|pending|incomplete)|\b(?:account|a/c|acct|card|sim|wallet|netbanking|yono)\b.{0,40}\b(?:will be|has been|is|are|got)\s+(?:temporarily\s+)?(?:blocked|suspended|deactivated|closed|frozen|on hold|locked)"#
    )
    private static let powerThreat = Pattern(#"\b(?:electricity|power|bijli)\b.{0,80}\b(?:disconnect|cut|discontinu)"#)
    private static let prize = Pattern(
        #"\b(?:you(?:'ve| have)? won|won (?:rs|inr|₹)|winner|lottery|lucky draw|kbc|jackpot|prize money|claim (?:your|now|the)|selected for (?:a )?(?:cash )?reward|gift card worth|reward points? (?:expir|worth))"#
    )
    private static let jobOffer = Pattern(
        #"\b(?:part[- ]?time|work from home|home based|daily income|earn)\b.{0,60}(?:rs\.?|₹|inr|per day|daily|/day|\d{4,})|\b(?:like (?:youtube )?videos|task based|telegram task|rate hotels)\b"#
    )
    private static let loanBait = Pattern(#"\b(?:instant loan|loan approved|pre-?approved loan|loan of (?:rs|₹|inr)).{0,60}\b(?:click|download|apply|link|app)"#)
    private static let urgent = Pattern(#"\b(?:immediately|urgent(?:ly)?|tonight|today itself|within (?:24|48) ?hrs?|last (?:warning|chance|reminder)|final notice)\b"#)

    public static func check(_ address: String, _ body: String) -> SpamVerdict? {
        let sender = SenderParser.parse(address)
        if case .business(_, .government) = sender { return nil }
        // A real code from a bank shouldn't vanish; scam texts rarely carry an OTP.
        if OtpExtractor.looksLikeOtp(body) && sender.isBusiness { return nil }

        let hasLink = link.occurs(in: body)
        let risky = riskyLink.occurs(in: body)
        let short = shortener.occurs(in: body)
        let hook = hasLink || phoneToCall.occurs(in: body) || chatLink.occurs(in: body)

        let reason: String?
        if powerThreat.occurs(in: body) { reason = "Threatens to cut your electricity" }
        else if kycThreat.occurs(in: body) { reason = "Warns your account or KYC will be blocked" }
        else if prize.occurs(in: body) { reason = "Says you won a prize or reward" }
        else if jobOffer.occurs(in: body) { reason = "Offers easy money for online work" }
        else if loanBait.occurs(in: body) { reason = "Pushes an instant loan app" }
        else { reason = nil }

        if sender.isBusiness {
            // Registered senders: only a dangerous link, or a prize claim with a link.
            if risky { return SpamVerdict(reason: reason.map { "\($0), with a suspicious link" } ?? "Has a suspicious link") }
            if let reason, prize.occurs(in: body), hasLink, short || urgent.occurs(in: body) { return SpamVerdict(reason: reason) }
            return nil
        }
        // Phone numbers and unknown senders: a scam story plus a hook, or a plainly dangerous link.
        if let reason, hook { return SpamVerdict(reason: reason) }
        if risky { return SpamVerdict(reason: "Has a suspicious link") }
        if short && urgent.occurs(in: body) { return SpamVerdict(reason: "Urgent message with a hidden link") }
        return nil
    }
}

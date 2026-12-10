import Foundation

/// Finds a one-time password in an SMS body, e.g.
/// "123456 is your OTP for login. Do not share it with anyone."
///
/// Rule of thumb: the message must mention an OTP-like keyword, and we pick the 4–8 digit number
/// closest to that keyword. Amounts (Rs 1500), dates, card endings (XX1234) and phone numbers are
/// skipped. Port of `core/OtpExtractor.kt`.
///
/// On iPhone the code itself is filled in by iOS (AutoFill from Messages); Sandesh only uses this
/// to decide that a message *is* a code, so it can stay in the main list where it's easy to see.
public enum OtpExtractor {
    private static let keyword = Pattern(
        #"\b(otp|one[\s-]?time[\s-]?pass(word|code)?|verification code|security code|auth(entication)? code|passcode|login code|code is|code|is your code)\b"#
    )

    // "code" phrases that are not one-time passwords: "promo code 2025", "PIN code 560001".
    // Blanked out (same length, so positions stay put) before looking for keywords.
    private static let notOtpCode = Pattern(
        #"\b(promo|coupon|discount|offer|referral|voucher|gift|pin|postal|zip|area|std|ifsc|swift|sort|product|item|tracking|booking|order)\s*code\b"#
    )

    // A standalone 4–8 digit number (also allows "123-456" / "123 456" style).
    private static let candidate = Pattern(
        #"(?<![\dA-Za-z₹.,/:-])(\d{3}[ -]\d{3}|\d{4,8})(?![\d.,/:]\d|[A-Za-z])"#, ignoreCase: false
    )

    // Words right before a number that mean "this is not an OTP". Whole words only: "for Amazon:"
    // or "for orders:" end in "on" / "rs" but say nothing about the number.
    private static let notOtpBefore = Pattern(
        #"(?<![A-Za-z])(rs\.?|inr|₹|amt|amount|a/c|acct|account|card|xx+|ending(?:\s+(?:in|with))?|ends\s+(?:in|with)|ref|txn|upi ref|no\.?|bal|balance|on|dated?)\s*[:#]?\s*$"#
    )

    // Keywords that only ever mean a one-time code (bare "code" is left out: "use code 2025 for 20% off").
    private static let strongKeyword = Pattern(
        #"\b(otp|one[\s-]?time[\s-]?pass(word|code)?|verification code|auth(entication)? code|passcode|login code|code is|is your code)\b"#
    )

    // From a phone number, only words that services use for one-time codes count. "code is" and a
    // bare "code" are left out: people text each other gate codes, PINs and booking numbers.
    private static let serviceOtpKeyword = Pattern(
        #"\b(otp|one[\s-]?time[\s-]?pass(word|code)?|verification code|auth(entication)? code|login code|is your (?:verification |login |one[\s-]?time |security )?code)\b"#
    )

    public static func looksLikeOtp(_ body: String) -> Bool { extract(body) != nil }

    /// Stricter than `looksLikeOtp`: the message must also use a keyword only one-time codes use.
    public static func isSurelyOtp(_ body: String) -> Bool {
        strongKeyword.occurs(in: notOtpCode.blanked(body)) && looksLikeOtp(body)
    }

    /// `looksLikeOtp` for a message from a phone number, where most messages are from people.
    public static func looksLikeOtpFromPerson(_ body: String) -> Bool {
        serviceOtpKeyword.occurs(in: notOtpCode.blanked(body)) && looksLikeOtp(body)
    }

    public static func extract(_ body: String) -> String? {
        let keywords = keyword.matches(in: notOtpCode.blanked(body))
        if keywords.isEmpty { return nil }

        let ns = body as NSString
        let best = candidate.matches(in: body)
            .filter { m in
                var start = max(0, m.first - 32)
                // Don't cut an emoji (two UTF-16 units) in half.
                if start > 0 { start = ns.rangeOfComposedCharacterSequence(at: start).location }
                let before = ns.substring(with: NSRange(location: start, length: m.first - start))
                return !notOtpBefore.occurs(in: before)
            }
            .map { m in (m, keywords.map { distance(m, $0) }.min()!) }
            .min { $0.1 < $1.1 }
        return best.map { $0.0.value.filter(\.isASCIIDigit) }
    }

    private static func distance(_ a: Pattern.Match, _ b: Pattern.Match) -> Int {
        if a.last < b.first { return b.first - a.last }
        if b.last < a.first { return a.first - b.last }
        return 0
    }
}

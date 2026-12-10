import Foundation

/// A small wrapper over `NSRegularExpression`, so the rules read like the Android app's Kotlin.
///
/// The patterns are copied from the Android `core` module. Java and ICU (which
/// `NSRegularExpression` uses) agree on everything they use: `\b`, bounded lookbehind,
/// `(?:...)` and case-insensitive matching. Positions are UTF-16 offsets on both platforms, so
/// "nearest number to the keyword" picks the same number.
struct Pattern {
    private let regex: NSRegularExpression

    init(_ pattern: String, ignoreCase: Bool = true) {
        // The patterns are fixed strings checked by the tests, so a bad one is a programming error.
        // swiftlint:disable:next force_try
        regex = try! NSRegularExpression(pattern: pattern, options: ignoreCase ? [.caseInsensitive] : [])
    }

    /// Whether the pattern occurs anywhere in `text`, like Kotlin's `containsMatchIn`.
    func occurs(in text: String) -> Bool {
        let ns = text as NSString
        return regex.firstMatch(in: text, range: NSRange(location: 0, length: ns.length)) != nil
    }

    /// Whether the whole of `text` matches, like Kotlin's `matches`. Only the first match is
    /// checked, so use it with patterns anchored by `^…$`, as all of Sandesh's are.
    func matchesWhole(_ text: String) -> Bool {
        let ns = text as NSString
        guard let m = regex.firstMatch(in: text, range: NSRange(location: 0, length: ns.length)) else { return false }
        return m.range.location == 0 && m.range.length == ns.length
    }

    /// Every match, with its capture groups ("" for a group that took no part).
    func matches(in text: String) -> [Match] {
        let ns = text as NSString
        return regex.matches(in: text, range: NSRange(location: 0, length: ns.length)).map { m in
            let groups = (0..<m.numberOfRanges).map { i -> String in
                let r = m.range(at: i)
                return r.location == NSNotFound ? "" : ns.substring(with: r)
            }
            return Match(range: m.range, groups: groups)
        }
    }

    /// The whole-string match, like Kotlin's `matchEntire`.
    func matchEntire(_ text: String) -> Match? {
        let length = (text as NSString).length
        return matches(in: text).first { $0.range.location == 0 && $0.range.length == length }
    }

    /// `text` with every match replaced by spaces of the same length, so positions stay put.
    func blanked(_ text: String) -> String {
        let out = NSMutableString(string: text)
        for m in regex.matches(in: text, range: NSRange(location: 0, length: out.length)).reversed() {
            out.replaceCharacters(in: m.range, with: String(repeating: " ", count: m.range.length))
        }
        return out as String
    }

    struct Match {
        let range: NSRange
        let groups: [String]
        var value: String { groups[0] }
        /// Index of the first UTF-16 unit, like Kotlin's `range.first`.
        var first: Int { range.location }
        /// Index of the last UTF-16 unit, like Kotlin's `range.last`.
        var last: Int { range.location + range.length - 1 }
    }
}

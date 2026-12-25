package app.sandesh.core

/**
 * Finds a one-time password in an SMS body, e.g.
 * "123456 is your OTP for login. Do not share it with anyone."
 *
 * Rule of thumb: the message must mention an OTP-like keyword, and we pick the
 * 4–8 digit number closest to that keyword. Amounts (Rs 1500), dates, card
 * endings (XX1234) and phone numbers are skipped.
 */
object OtpExtractor {
    private val keyword = Regex(
        """\b(otp|one[\s-]?time[\s-]?pass(word|code)?|verification code|security code|auth(entication)? code|passcode|login code|code is|code|is your code)\b""",
        RegexOption.IGNORE_CASE,
    )

    // "code" phrases that are not one-time passwords: "promo code 2025", "PIN code 560001".
    // Blanked out (same length, so positions stay put) before looking for keywords.
    private val notOtpCode = Regex(
        """\b(promo|coupon|discount|offer|referral|voucher|gift|pin|postal|zip|area|std|ifsc|swift|sort|product|item|tracking|booking|order)\s*code\b""",
        RegexOption.IGNORE_CASE,
    )

    // A standalone 4–8 digit number (also allows "123-456" / "123 456" style).
    private val candidate = Regex("""(?<![\dA-Za-z₹.,/:-])(\d{3}[ -]\d{3}|\d{4,8})(?![\d.,/:]\d|[A-Za-z])""")

    // Words right before a number that mean "this is not an OTP". Whole words only: "for Amazon:"
    // or "for orders:" end in "on" / "rs" but say nothing about the number. (A lookbehind rather
    // than \b, so "₹", which isn't a word character, still counts after a space.)
    private val notOtpBefore = Regex(
        """(?<![A-Za-z])(rs\.?|inr|₹|amt|amount|a/c|acct|account|card|xx+|ending(?:\s+(?:in|with))?|ends\s+(?:in|with)|ref|txn|upi ref|no\.?|number|bal|balance|on|dated?)\s*[:#]?\s*$""",
        RegexOption.IGNORE_CASE,
    )

    fun looksLikeOtp(body: String): Boolean = extract(body) != null

    // Keywords that only ever mean a one-time code (bare "code" is left out: "use code 2025 for 20% off").
    private val strongKeyword = Regex(
        """\b(otp|one[\s-]?time[\s-]?pass(word|code)?|verification code|auth(entication)? code|passcode|login code|code is|is your code)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Stricter than [looksLikeOtp], for anything that can't be undone (deleting old OTPs):
     * the message must also use a keyword that only one-time codes use.
     */
    fun isSurelyOtp(body: String): Boolean =
        if (Region.isUs) UsOtp.isSurelyOtp(body) else strongKeyword.containsMatchIn(notOtpCode.replace(body) { " ".repeat(it.value.length) }) && looksLikeOtp(body)

    /**
     * Whether an OTP-looking message may be deleted automatically. Never one from a phone number:
     * that may be a friend ("my gate code is 4582"), and a delete can't be undone.
     */
    fun mayAutoDelete(address: String, body: String): Boolean {
        if (Region.isUs) return UsSender.of(address) == UsSender.TRUSTED && isSurelyOtp(body)
        val sender = SenderParser.parse(address)
        if (sender is Sender.Person) return false
        if (sender is Sender.Unknown && address.count { it.isDigit() } >= 10 && address.none { it.isLetter() }) return false
        return isSurelyOtp(body)
    }

    // From a phone number, only words that services use for one-time codes count. "code is" and a
    // bare "code" are left out: people text each other gate codes, PINs and booking numbers.
    private val serviceOtpKeyword = Regex(
        """\b(otp|one[\s-]?time[\s-]?pass(word|code)?|verification code|auth(entication)? code|login code|is your (?:verification |login |one[\s-]?time |security )?code)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** [looksLikeOtp] for a message from a phone number, where most messages are from people. */
    fun looksLikeOtpFromPerson(body: String): Boolean =
        if (Region.isUs) UsOtp.looksLikeOtpFromNumber(body) else serviceOtpKeyword.containsMatchIn(notOtpCode.replace(body) { " ".repeat(it.value.length) }) && looksLikeOtp(body)

    /**
     * A bank alert whose only mention of an OTP is its footer: "Rs.2000 withdrawn from Card x1234.
     * Never share your OTP. Not you? SMS BLOCK 1234". The number there is not a code. Without money
     * having moved the footer still counts, because some real codes come with no other clue:
     * "Use 482913 to log in to NetBanking. Do not share OTP with anyone."
     */
    private fun isAlertWithOtpFooter(body: String): Boolean =
        MoneyMoved.reported(body) && !keyword.containsMatchIn(FooterStripper.stripShareWarnings(notOtpCode.replace(body, " ")))

    fun extract(body: String): String? {
        if (Region.isUs) return UsOtp.extract(body)
        if (isAlertWithOtpFooter(body)) return null
        val keywords = keyword.findAll(notOtpCode.replace(body) { " ".repeat(it.value.length) }).map { it.range }.toList()
        if (keywords.isEmpty()) return null

        return candidate.findAll(body)
            .filterNot { m ->
                val before = body.substring(maxOf(0, m.range.first - 32), m.range.first)
                notOtpBefore.containsMatchIn(before)
            }
            .minByOrNull { m -> keywords.minOf { k -> distance(m.range, k) } }
            ?.value
            ?.filter { it.isDigit() }
    }

    private fun distance(a: IntRange, b: IntRange): Int = when {
        a.last < b.first -> b.first - a.last
        b.last < a.first -> a.first - b.last
        else -> 0
    }
}

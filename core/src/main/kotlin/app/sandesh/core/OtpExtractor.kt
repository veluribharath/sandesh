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

    // A standalone 4–8 digit number (also allows "123-456" / "123 456" style).
    private val candidate = Regex("""(?<![\dA-Za-z₹.,/:-])(\d{3}[ -]\d{3}|\d{4,8})(?![\d.,/:]\d|[A-Za-z])""")

    // Words right before a number that mean "this is not an OTP".
    private val notOtpBefore = Regex(
        """(rs\.?|inr|₹|amt|amount|a/c|acct|account|card|xx+|ending|ref|txn|upi ref|no\.?|bal|balance|on|dated?)\s*[:#]?\s*$""",
        RegexOption.IGNORE_CASE,
    )

    fun looksLikeOtp(body: String): Boolean = extract(body) != null

    fun extract(body: String): String? {
        val keywords = keyword.findAll(body).map { it.range }.toList()
        if (keywords.isEmpty()) return null

        return candidate.findAll(body)
            .filterNot { m ->
                val before = body.substring(maxOf(0, m.range.first - 12), m.range.first)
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

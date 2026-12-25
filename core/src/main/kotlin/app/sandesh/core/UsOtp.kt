package app.sandesh.core

/**
 * One-time codes as US services write them: "G-482913 is your Google verification code",
 * "Your Chase code is 12345678", "Your code:123456". Used by [OtpExtractor] in the US edition.
 */
internal object UsOtp {
    private val opt = RegexOption.IGNORE_CASE

    // Codes that aren't one-time passwords. Blanked out, same length, so positions stay put.
    private val notOtpCode = Regex(
        """\b(promo|coupon|discount|offer|referral|savings|gift|zip|area|postal|dress|qr|bar|tracking|order|booking|product|item|source|gate|door|garage|building|entry|lock\s?box|locker|alarm|wi-?fi|error)\s*code\b""", opt,
    )
    private val keyword = Regex(
        """\b(otp|pass\s?code|one[\s-]?time\s+(?:pass\w*|pin|code)|(?:temporary|security|verification)\s+pin|code)\b""", opt,
    )
    // "Use code 2026 for 20% off" is an offer.
    private val offer = Regex("""\d\s?% ?off|\$\d+ off|\boff (?:your|any|all)\b|\b(?:free shipping|shop now|coupon|sale|bogo)\b|\b(?:use|apply) code \w+ at checkout\b""", opt)
    // From an ordinary number, where a friend may be sending a gate code, it takes the wording a service uses.
    private val serviceWording = Regex(
        """(?:\b(?:otp|pass\s?code|(?:verification|security|confirmation|authenti\w+|authorization|log-?\s?in|sign-?\s?in|access)\s+code|one[\s-]?time\s+(?:pass\w*|pin|code)|is your (?:\w+\s){0,4}code)\b|\byour (?:[\w.&'-]+\s){0,4}code(?: is\b|:)|\b(?:never|do not|don't) (?:share|give) (?:this|your) code\b)""", opt,
    )

    // 4–8 digits, or "123-456" / "123 456", with an optional "G-" in front. Never part of a phone
    // number, a price, a date or a link.
    private val candidate = Regex("""(?<![\d$.,/A-Za-z=-])(?<!\d:)(?:[A-Za-z]{1,3}-)?(\d{3}[ -]\d{3}|(?<!\d{3} )\d{4}|\d{5,8})(?![\d%A-Za-z-]|[.,/:]\d| \d)""")
    private val notOtpBefore = Regex(
        """(?<![A-Za-z])(\$|card|acct\.?|account (?:number|no\.?)|ending(?:\s+(?:in|with))?|ends\s+(?:in|with)|order|ref(?:erence)?|zip|call|text|stop to|help to|apt|suite|ste|unit|room|route|balance|copyright)\s*[:#.]?\s*$""", opt,
    )

    // "Account 4417" is the end of an account number; "verify your account: 482913" is a code.
    private val accountBefore = Regex("""\baccount\s+$""", opt)

    // For deleting old codes, which can't be undone. A booking, pickup or door code is needed again,
    // whatever else the text says, so any hint of one keeps the message.
    private val neededLater = Regex(
        """\b(?:pick[\s-]?up|locker|lock|door|gate|garage|building|property|unit|room|apartment|parking|reservation|booking|appointment|order|flight|hotel|check-?\s?in|meeting|conference|webinar|ticket|gift|member\w*|backup|recovery|access code)\b""", opt,
    )
    private val oneTimeOnly = Regex(
        """\b(?:otp|(?:verification|security|authenti\w+|authorization|log-?\s?in|sign-?\s?in)\s+code|one[\s-]?time\s*(?:pass\w*|pin|code)|(?:temporary|verification)\s+pin)\b""", opt,
    )
    private val codeWarning = Regex("""\b(?:never|do not|don'?t|not)\s+(?:share|give)\b|\bexpires?\b|\bvalid for\b|\b(?:log|sign)(?:ging|ing)?[\s-]?in\b""", opt)

    /** Certain enough to delete once it's old. "Hinge code: 118204" on its own is not. */
    fun isSurelyOtp(body: String): Boolean =
        extract(body) != null && !neededLater.containsMatchIn(body) && (oneTimeOnly.containsMatchIn(body) || codeWarning.containsMatchIn(body))

    fun extract(body: String): String? {
        if (offer.containsMatchIn(body)) return null
        val keywords = keyword.findAll(blank(body)).map { it.range }.toList()
        if (keywords.isEmpty()) return null
        return candidate.findAll(body)
            .filterNot { m ->
                val before = body.substring(maxOf(0, m.range.first - 24), m.range.first)
                notOtpBefore.containsMatchIn(before) || (m.groupValues[1].length == 4 && accountBefore.containsMatchIn(before))
            }
            .minByOrNull { m -> keywords.minOf { k -> gap(m.range, k) } }
            ?.groupValues?.get(1)?.filter { it.isDigit() }
    }

    fun looksLikeOtpFromNumber(body: String): Boolean =
        serviceWording.containsMatchIn(blank(body)) && extract(body) != null

    private fun blank(body: String) = notOtpCode.replace(body) { " ".repeat(it.value.length) }

    private fun gap(a: IntRange, b: IntRange): Int = when {
        a.last < b.first -> b.first - a.last
        b.last < a.first -> a.first - b.last
        else -> 0
    }
}

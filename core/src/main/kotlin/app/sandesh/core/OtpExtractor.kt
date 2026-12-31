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

    // The ones above that name something other than an offer: "18% GST for booking code 482913".
    private val neutralCode = Regex(
        """\b(pin|postal|zip|area|std|ifsc|swift|sort|product|item|tracking|booking|order)\s*code\b""",
        RegexOption.IGNORE_CASE,
    )

    // A standalone 4–8 digit number (also allows "123-456" / "123 456" style).
    private val candidate = Regex("""(?<![\dA-Za-z₹.,/:-])(\d{3}[ -]\d{3}|\d{4,8})(?![\d.,/:]\d|[A-Za-z])""")

    // Words that only services sending one-time codes use, unlike a bare "code".
    private const val CODE_NAME =
        """(?:otp|passcode|one[\s-]?time[\s-]?pass(?:word|code)?|(?:verification|security|auth(?:entication)?|log[\s-]?in|sign[\s-]?in)\s+code)"""

    // How Facebook words it. Any other "confirmation code" may be a hotel or flight booking.
    private const val FB_CODE =
        """(?:FB-\d{4,8}\s+is\s+your\s+(?:[\w.&'-]+\s+){0,3}confirmation\s+code|confirmation\s+code\s+is\s*:?\s*FB-\d{4,8})"""

    // A code joined to the letters or punctuation before it, which [candidate] skips because order
    // and reference numbers look the same: "G-482913 is your Google verification code",
    // "Your verification code is G-482913", "FB-48291 is your Facebook confirmation code",
    // "OTP:482913". The words around it have to say that it's a code.
    // (Write [-:], never [:-]: Android's regex engine takes "[:" as the start of a named class.)
    private val joinedCode = Regex(
        """(?<![\w-])(?:[A-Z]{1,3}-(\d{4,8})\s+is\s+your\s+(?:[\w.&'-]+\s+){0,3}$CODE_NAME\b""" +
            """|FB-(\d{4,8})\s+is\s+your\s+(?:[\w.&'-]+\s+){0,3}confirmation\s+code\b""" +
            """|confirmation\s+code\s+is\s*:?\s*FB-(\d{4,8})(?![\w-]|[.,/:]\d)""" +
            """|$CODE_NAME(?:\s+is\s*:?|\s*:)\s*[A-Z]{1,3}-(\d{4,8})(?![\w-]|[.,/:]\d)""" +
            """|$CODE_NAME(?:\s+is)?\s*[-:](\d{3}[ -]\d{3}|\d{4,8})(?![\w-]|[.,/:]\d))""",
        RegexOption.IGNORE_CASE,
    )

    // "20% off", "Rs 100 cashback", "at checkout": the message is selling something. Not any
    // percentage ("18% GST", "12% interest"), "Cashback SBI Card" or an address ("Flat 402").
    private val offerWords = Regex(
        """\d\s*%\s*(?:off|discount|cash\s?back|extra|instant|savings?|back|bonus)\b|\b(?:up\s?to|flat|extra|additional|save|get|enjoy)\s+\d[\d.]*\s*%|\bfor\s+\d[\d.]*\s*%\s+on\b""" +
            """|\b(?:rs\.?|inr)\s*\d[\d,]*(?:/-)?\s*off\b|₹\s*\d[\d,]*(?:/-)?\s*off\b|\b(?:discount|(?!${MoneyMoved.OFFER_CARD})cashback|offers?|coupon|voucher|(?<!point of )sale|bogo|hurry|at checkout|(?:order|shop|buy|book) now|free (?:delivery|shipping|gift)|(?:on|off|for) your (?:next|first) (?:order|purchase|ride|booking)|save\s+(?:up\s?to\s+)?(?:rs\.?|inr|₹)\s*\d+|flat\s+(?:rs\.?|inr|₹)\s*\d+|flat\s+\d+\s*(?:/-\s*)?off)\b""",
        RegexOption.IGNORE_CASE,
    )

    // Wording that makes even a bare "code" a one-time one, whatever is being sold beside it.
    private val oneTimeWords = Regex(
        """\b$CODE_NAME\b|\bconfirmation code\b|\b(?:to|for)\s+(?:log|sign)(?:ging|ing)?[\s-]?(?:in|up)\b|\bverif(?:y|ication)\b|\bto\s+(?:authori[sz]e|authenticate|approve|reset|continue|proceed|access\s+(?:your|the|this))\b|\b(?:to|for)\s+regist(?:er|ration)\b|\b(?:valid(?!\s+on\b)|expir(?:es?|ing))\b[^.]{0,20}\b(?:\d{1,3}|an?|one|two|three|five|ten|fifteen|thirty|few)\s*min(?:s|utes?)?\b(?!\s+(?:order|spend|purchase|cart|bill|booking|value|transaction))|\b(?:do not|don'?t|never)\s+share\b""",
        RegexOption.IGNORE_CASE,
    )
    // "Login with OTP and use code 2025": how to sign in, not what the number is.
    private val withOtp = Regex("""\b(?:with|via|using|by)\s+(?:an?\s+)?otp\b(?!\s*[-:]?\s*\d)""", RegexOption.IGNORE_CASE)
    private val bareCode = Regex("""\bcode\b""", RegexOption.IGNORE_CASE)
    // "Use code 2025": how offers put it, so the offer itself may be in another sentence.
    private val useCode = Regex("""\b(?:use|using|apply|with)\s+(?:the\s+|our\s+)?code\b""", RegexOption.IGNORE_CASE)
    // "Your code is 2025. Use it at checkout."
    private val useIt = Regex("""^\s*(?:use|apply)\s+(?:it|this)\b""", RegexOption.IGNORE_CASE)
    private val sentenceEnd = Regex("""[!?\n]|(?<!\brs)\.(?=\s|$)""", RegexOption.IGNORE_CASE)

    private val percent = Regex("""\d\s*%""")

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
        """\b(otp|one[\s-]?time[\s-]?pass(word|code)?|verification code|auth(entication)? code|passcode|(?:log|sign)[\s-]?in code|$FB_CODE|code is|is your code)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Stricter than [looksLikeOtp], for anything that can't be undone (deleting old OTPs):
     * the message must also use a keyword that only one-time codes use, and not look like an offer.
     * Any percentage counts as one here, because keeping an old OTP does less harm than losing a coupon.
     */
    fun isSurelyOtp(body: String): Boolean =
        strongKeyword.containsMatchIn(notOtpCode.replace(body) { " ".repeat(it.value.length) }) && looksLikeOtp(body) &&
            !mayBeOffer(body) && (!percent.containsMatchIn(body) || saysOneTime(body))

    /**
     * Whether an OTP-looking message may be deleted automatically. Never one from a phone number:
     * that may be a friend ("my gate code is 4582"), and a delete can't be undone.
     */
    fun mayAutoDelete(address: String, body: String): Boolean {
        val sender = SenderParser.parse(address)
        if (sender is Sender.Person) return false
        if (sender is Sender.Unknown && address.count { it.isDigit() } >= 10 && address.none { it.isLetter() }) return false
        return isSurelyOtp(body)
    }

    // From a phone number, only words that services use for one-time codes count. "code is" and a
    // bare "code" are left out: people text each other gate codes, PINs and booking numbers.
    private val serviceOtpKeyword = Regex(
        """\b(otp|one[\s-]?time[\s-]?pass(word|code)?|verification code|auth(entication)? code|(?:log|sign)[\s-]?in code|$FB_CODE|is your (?:verification |login |one[\s-]?time |security )?code)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** [looksLikeOtp] for a message from a phone number, where most messages are from people. */
    fun looksLikeOtpFromPerson(body: String): Boolean =
        serviceOtpKeyword.containsMatchIn(notOtpCode.replace(body) { " ".repeat(it.value.length) }) && looksLikeOtp(body)

    /**
     * A bank alert whose only mention of an OTP is its footer: "Rs.2000 withdrawn from Card x1234.
     * Never share your OTP. Not you? SMS BLOCK 1234". The number there is not a code. Without money
     * having moved the footer still counts, because some real codes come with no other clue:
     * "Use 482913 to log in to NetBanking. Do not share OTP with anyone."
     */
    private fun isAlertWithOtpFooter(body: String): Boolean =
        MoneyMoved.reported(body) && !keyword.containsMatchIn(FooterStripper.stripShareWarnings(notOtpCode.replace(body, " ")))

    /** An offer that never says, outside a "never share your OTP" footer, that its code is a one-time one. */
    private fun mayBeOffer(body: String): Boolean =
        offerWords.containsMatchIn(body) && !saysOneTime(body)

    private fun saysOneTime(text: String): Boolean =
        oneTimeWords.containsMatchIn(withOtp.replace(FooterStripper.stripShareWarnings(text), " "))

    /**
     * Whether the code or number at [at] belongs to an offer: "Use code 2025 for 20% off". Judged by
     * its own sentence, so a real code beside an offer still counts: "482913 is your OTP. Get 20% off!"
     */
    private fun inOfferSentence(body: String, at: IntRange): Boolean {
        val start = sentenceEnd.findAll(body).lastOrNull { it.range.last < at.first }?.range?.last?.plus(1) ?: 0
        val end = sentenceEnd.find(body, at.last + 1)?.range?.first ?: body.length
        val sentence = neutralCode.replace(body.substring(start, end), " ")
        if (!bareCode.containsMatchIn(sentence) || saysOneTime(sentence)) return false
        if (offerWords.containsMatchIn(sentence)) return true
        if (useCode.containsMatchIn(sentence)) return mayBeOffer(body)
        // After "Your code is 2025.", only a "Use it ..." sentence that names the offer itself counts.
        // Skip blanks, so "2025!!" and a new line after the full stop don't hide it.
        val next = body.substring(end).split(sentenceEnd).firstOrNull { it.isNotBlank() }.orEmpty()
        return useIt.containsMatchIn(next) && mayBeOffer(next)
    }

    /** Whether the message gives a number as an offer's code: "Use code 2025 for 20% off". */
    fun hasOfferCode(body: String): Boolean =
        bareCode.containsMatchIn(body) && candidate.findAll(body).any { inOfferSentence(body, it.range) }

    fun extract(body: String): String? {
        if (isAlertWithOtpFooter(body)) return null
        val all = keyword.findAll(notOtpCode.replace(body) { " ".repeat(it.value.length) }).map { it.range }.toList()
        // An offer's "code" says nothing about the other numbers in the message, such as the year in
        // "Use code 2025 for 20% off. Valid till 31 Dec 2026", and neither does a "never share your
        // OTP" footer under an offer.
        val keywords = all.filterNot { inOfferSentence(body, it) }
        if (keywords.isEmpty()) return null
        if (keywords.size < all.size && !saysOneTime(body) && onlyInShareWarning(body, keywords)) return null
        joinedCode.find(body)?.let { m -> return m.groupValues.drop(1).first { it.isNotEmpty() }.filter { it.isDigit() } }

        return candidate.findAll(body)
            .filterNot { m ->
                val before = body.substring(maxOf(0, m.range.first - 32), m.range.first)
                notOtpBefore.containsMatchIn(before) || inOfferSentence(body, m.range)
            }
            .minByOrNull { m -> keywords.minOf { k -> distance(m.range, k) } }
            ?.value
            ?.filter { it.isDigit() }
    }

    /** Whether every one of [keywords] sits in a "never share your OTP" footer, or in "Login via OTP". */
    private fun onlyInShareWarning(body: String, keywords: List<IntRange>): Boolean = keywords.all { k ->
        val start = sentenceEnd.findAll(body).lastOrNull { it.range.last < k.first }?.range?.last?.plus(1) ?: 0
        val end = sentenceEnd.find(body, k.last + 1)?.range?.first ?: body.length
        val sentence = notOtpCode.replace(body.substring(start, end), " ")
        !keyword.containsMatchIn(withOtp.replace(FooterStripper.stripShareWarnings(sentence), " "))
    }

    private fun distance(a: IntRange, b: IntRange): Int = when {
        a.last < b.first -> b.first - a.last
        b.last < a.first -> a.first - b.last
        else -> 0
    }
}

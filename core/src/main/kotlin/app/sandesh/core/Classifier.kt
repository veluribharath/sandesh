package app.sandesh.core

/**
 * Sorts an SMS into one of the four tabs, using simple rules that run on the phone.
 *
 * Order matters:
 *  1. OTPs first, whoever sent them (banks sometimes send OTPs from -T or -S headers).
 *     From a phone number it takes a word only services use ("OTP", "verification code"),
 *     so a friend's "my gate code is 4582" stays in Personal.
 *  2. Real people (phone numbers) go to Personal.
 *  3. Business headers: the TRAI suffix decides most cases (-P is always a promotion).
 *  4. Headers without a suffix: look at the words in the message.
 */
object Classifier {
    private val money = Regex(
        """(rs\.?|inr|₹)\s?[\d,]+(\.\d+)?|\b(debited|credited|spent|withdrawn|txn|transaction|upi|a/c|acct|avl bal|available balance|emi|bill|due|statement|refund|payment|paid|received)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val promo = Regex(
        // "toll-free" is a helpline in a bank alert, not an offer.
        """\b(offer|sale|discount|% ?off|flat \d+|deal|coupon|voucher|win|winner|(?<!toll[- ])free|hurry|limited time|shop now|buy now|click|t&c|apply now|pre-?approved|upgrade|exclusive)\b""",
        RegexOption.IGNORE_CASE,
    )

    // Money that has actually moved. A real alert wins over footer words like "Not you? Click
    // here" unless it also pushes a sale or a loan.
    private val amount = Regex("""(rs\.?|inr|₹)\s?[\d,]+(\.\d+)?""", RegexOption.IGNORE_CASE)
    private val moneyMoved = Regex("""\b(debited|credited|withdrawn|spent)\b""", RegexOption.IGNORE_CASE)
    private val notMovedYet = Regex("""\bwill be (debited|credited)\b|\bget (rs\.?|inr|₹)""", RegexOption.IGNORE_CASE)
    private val hardPromo = Regex(
        """\b(sale|% ?off|flat \d+|shop now|buy now|apply now|pre-?approved|loan offer|limited time|hurry|offer)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun classify(sms: Sms): Category = classify(sms.address, sms.body)

    /** Like [classify], but the user's [override] for this sender wins over the rules. */
    fun classify(address: String, body: String, override: CategoryOverride?): Category {
        if (override == null) return classify(address, body)
        if (override.keepOtps && OtpExtractor.looksLikeOtp(body)) return Category.OTP
        return override.category
    }

    fun classify(address: String, body: String): Category {
        val sender = SenderParser.parse(address)
        val otp = if (sender is Sender.Person) OtpExtractor.looksLikeOtpFromPerson(body) else OtpExtractor.looksLikeOtp(body)
        if (otp) return Category.OTP

        return when (sender) {
            is Sender.Person -> Category.PERSONAL
            is Sender.Business -> when (sender.type) {
                MessageType.PROMOTIONAL -> Category.PROMOTIONS
                MessageType.TRANSACTIONAL, MessageType.GOVERNMENT -> Category.TRANSACTIONS
                // Service messages are mostly updates (deliveries, bills), but some
                // brands also use them for "service-implicit" marketing.
                MessageType.SERVICE -> byContent(body, default = Category.TRANSACTIONS)
                null -> byContent(body, default = Category.TRANSACTIONS)
            }
            is Sender.Unknown -> byContent(body, default = Category.PERSONAL)
        }
    }

    private fun byContent(body: String, default: Category): Category {
        val isMoney = money.containsMatchIn(body)
        val isPromo = promo.containsMatchIn(body)
        val moved = amount.containsMatchIn(body) && moneyMoved.containsMatchIn(body) && !notMovedYet.containsMatchIn(body)
        return when {
            moved && !hardPromo.containsMatchIn(body) -> Category.TRANSACTIONS
            isMoney && !isPromo -> Category.TRANSACTIONS
            isPromo -> Category.PROMOTIONS
            else -> default
        }
    }
}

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
 *  5. RCS business chats: the words decide, and offers are the default.
 */
object Classifier {
    private val money = Regex(
        """${MoneyMoved.CURRENCY}[\d,]+(\.\d+)?|\b(debited|credited|spent|withdrawn|txn|transaction|upi|a/c|acct|avl bal|available balance|emi|bill|due|statement|refund|payment|paid|received)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val promo = Regex(
        // "toll-free" is a helpline in a bank alert, not an offer.
        """\b(offer|sale|discount|% ?off|flat \d+|deal|coupon|voucher|win|winner|(?<!toll[- ])free|hurry|limited time|shop now|buy now|click|t&c|apply\s+(?:now|today|here|online)|pre-?approved|upgrade|exclusive)\b""",
        RegexOption.IGNORE_CASE,
    )

    // Money that has actually moved. A real alert wins over footer words like "Not you? Click
    // here" unless it also pushes a sale or a loan.
    private val amount = Regex("""${MoneyMoved.CURRENCY}[\d,]+(\.\d+)?""", RegexOption.IGNORE_CASE)
    private val moneyMoved = Regex("""\b(debited|credited|withdrawn|spent|paid|deducted|charged|refunded)\b""", RegexOption.IGNORE_CASE)
    // SBI-style alerts with no currency sign: "A/C X9012 debited by 349.00".
    private val verbAmount = Regex("""\b(?:debited|credited)\s+(?:by|for|with)\s+\d[\d,]*(?:\.\d{1,2})?""", RegexOption.IGNORE_CASE)
    private val notMovedYet = Regex("""\bwill be (debited|credited)\b|\bget (rs\.?|inr|₹)""", RegexOption.IGNORE_CASE)
    private val hardPromo = Regex(
        """\b(sale|% ?off|flat \d+|shop now|buy now|apply\s+(?:now|today|here|online)|pre-?approved|loan offer|limited time|hurry|offer)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun classify(sms: Sms): Category = classify(sms.address, sms.body)

    /** Like [classify], but the user's [override] for this sender wins over the rules. */
    fun classify(address: String, body: String, override: CategoryOverride?): Category {
        if (override == null) return classify(address, body)
        if (override.keepOtps && looksLikeOtp(address, body)) return Category.OTP
        return override.category
    }

    fun classify(address: String, body: String): Category {
        if (Region.isUs) return UsClassifier.classify(address, body)
        val sender = SenderParser.parse(address)
        if (looksLikeOtp(sender, body)) return Category.OTP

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
            // RCS business chats are mostly offers; a real alert or bill still lands in Bank.
            is Sender.Agent -> byContent(body, default = Category.PROMOTIONS)
            is Sender.Unknown -> byContent(body, default = Category.PERSONAL)
        }
    }

    /** Whether a message from [address] is a one-time code, as the tabs see it. */
    fun looksLikeOtp(address: String, body: String): Boolean =
        if (Region.isUs) UsClassifier.looksLikeOtp(UsSender.of(address), body) else looksLikeOtp(SenderParser.parse(address), body)

    /** From a phone number (most likely a person) only service-style code words count. */
    private fun looksLikeOtp(sender: Sender, body: String): Boolean =
        if (sender is Sender.Person) OtpExtractor.looksLikeOtpFromPerson(body) else OtpExtractor.looksLikeOtp(body)

    private fun byContent(body: String, default: Category): Category {
        val isMoney = money.containsMatchIn(body)
        val isPromo = promo.containsMatchIn(body)
        val moved = (amount.containsMatchIn(body) && moneyMoved.containsMatchIn(body) || verbAmount.containsMatchIn(body)) &&
            !notMovedYet.containsMatchIn(body)
        return when {
            // "Rs 500 spent on Card XX1234 ... Cashback offer: T&C apply" is still a bank alert.
            MoneyMoved.reportedOnAccount(body) -> Category.TRANSACTIONS
            moved && !hardPromo.containsMatchIn(body) -> Category.TRANSACTIONS
            isMoney && !isPromo -> Category.TRANSACTIONS
            isPromo -> Category.PROMOTIONS
            else -> default
        }
    }
}

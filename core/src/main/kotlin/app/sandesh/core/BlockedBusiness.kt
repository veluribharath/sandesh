package app.sandesh.core

/**
 * What still reaches the user from a business they blocked.
 *
 * A business texts from many sender IDs (AX-HDFCBK-S, VM-HDFCBK-T…), and which one carries a
 * message is up to the operator. So a block covers them all, and the message itself decides:
 * adverts and order updates are hidden, while one-time codes and anything about the user's account or money get
 * through. When in doubt about a bank, show it: an advert too many is better than a missed debit.
 */
object BlockedBusiness {
    private val opt = RegexOption.IGNORE_CASE
    // Words that can make a message about the user's own account rather than the business's wares.
    private val accountWords = Regex(
        """\b(?:a/c|acct|accounts?|ac\s+(?:no|ending|[x*]+\d+)|(?:debit|credit|atm)\s+card|card\s+(?:no|ending|[x*.]*\d+)|net\s?banking|upi|loan|emi|cheque|chq|beneficiary|payee|mandate|autopay|nach|kyc|nominee|premium|overdue|payment\s+due|bill|m?pin|password|txn|transaction|wallet|(?:e-?)?statement\s+(?:for|of|is|has|dated))\b""", opt,
    )
    // "Not you?" and friends say it all by themselves, even with "click" or "offer" in the footer.
    private val securityAlert = Regex(
        """\bnot\s+(?:done\s+by\s+)?(?:you|u)\s*\?|\bif\s+(?:this\s+)?(?:was\s+|is\s+)?not\s+(?:done\s+by\s+)?you\b|\bif\s+you\s+(?:did\s+not|didn'?t|have\s+not|haven'?t)\s+(?:do|done|make|made|initiate|request|authori[sz]e|perform)|\b(?:unauthori[sz]ed|suspicious)\b""", opt,
    )
    // Trouble, but adverts can say these too ("your new device at 20% off"), so only about an account.
    private val trouble = Regex(
        """\b(?:declined|failed|new\s+device|(?:blocked|locked|suspended|deactivated|dishonou?red|bounced))\b""", opt,
    )
    // Something happened to the account, or has to be done about it. "Eligible for a loan" and
    // "your account has 200 coins waiting" name one too, but say neither.
    private val accountEvent = Regex(
        """\b(?:due|overdue|generated|returned|added|removed|registered|activated|linked|changed|updated?|reset|statement|balance|debited|credited|received|processed|successful(?:ly)?|completed|renew(?:ed|al)|expir(?:es?|ed|ing|y)|matur(?:es?|ed|ity)|cancel(?:led|ed)|pending|(?<!pre-)(?<!pre)approved|sanctioned|disbursed|closed|refund(?:ed)?|reversed|suspension|bill\s+(?:amount|for|no|of))\b""", opt,
    )
    // Bills and changes that matter whatever else the text says: "Your card bill is due on 5 Jan.
    // Click to pay and earn points" is still a bill, though its words sort it into Deals.
    private val mustSee = Regex(
        """\b(?:is|are|was|amount|total|payment|emi|bill)\s+due\b|\bdue\s+(?:on|by|date)\b|\boverdue\b|\breturned\b|\b(?:has|have)\s+been\s+(?:changed|reset|closed|returned|refunded|reversed)\b|\brefund\s+(?:of|has|is|was|initiated|processed)\b""", opt,
    )
    private val pitch = Regex(
        """\beligible\s+for\b|\bearn\b|\bcash\s?back\b|\breward\s+points?\b|\bcheck\s+out\b|\bknow\s+more\b|\bexplore\b|\b(?:life\s?time|zero)[\s-](?:zero[\s-])?(?:free|fee)\b""", opt,
    )

    fun getsThrough(address: String, body: String): Boolean {
        val type = (SenderParser.parse(address) as? Sender.Business)?.type
        if (MoneyMoved.reportedOnAccount(body)) return true
        return when (type) {
            // Indian rules keep these two for codes, bank alerts and government notices.
            MessageType.TRANSACTIONAL, MessageType.GOVERNMENT -> true
            // Registered as adverts: "use code 2025" is a coupon here, so only a certain code counts.
            MessageType.PROMOTIONAL -> OtpExtractor.isSurelyOtp(body)
            MessageType.SERVICE, null ->
                OtpExtractor.looksLikeOtp(body) ||
                    securityAlert.containsMatchIn(body) ||
                    (trouble.containsMatchIn(body) && accountWords.containsMatchIn(body)) ||
                    (mustSee.containsMatchIn(body) && accountWords.containsMatchIn(body)) ||
                    // On an account it doesn't number: "Rs 500 debited via UPI. Offer: ...".
                    MoneyMoved.reportedSpend(body) ||
                    (Classifier.classify(address, body) == Category.TRANSACTIONS && isAboutAccount(address, body))
        }
    }

    /**
     * Whether an earlier text from a blocked business keeps its chat in the inbox. An alert does; a
     * code only until [textsSince] more than one other text has come, as nobody needs it for long.
     */
    fun keepsChat(address: String, body: String, textsSince: Int): Boolean =
        getsThrough(address, body) && (textsSince <= 1 || !OtpExtractor.looksLikeOtp(body))

    private fun isAboutAccount(address: String, body: String): Boolean =
        FinanceParser.parse(address, body) != null ||
            // From a wallet every text parses as being about it, so ask for some detail as well.
            AccountParser.parse(address, body)?.let { it.last4 != null || it.balance != null || it.availableLimit != null || it.totalDue != null } == true ||
            (accountWords.containsMatchIn(body) && accountEvent.containsMatchIn(body) && !pitch.containsMatchIn(body))
}

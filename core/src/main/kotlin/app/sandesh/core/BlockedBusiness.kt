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
    // Words that make a message about the user's own account rather than the business's wares.
    private val accountWords = Regex(
        """\b(?:a/c|acct|accounts?|(?:debit|credit|atm)\s+card|card\s+(?:no|ending|x+\d)|net\s?banking|upi|loan|emi|cheque|chq|beneficiary|payee|mandate|autopay|nach|kyc|nominee|premium|overdue|payment\s+due|bill)\b""", opt,
    )
    // "Not you?" and friends: a security alert, even with "click" or "offer" in its footer.
    private val alarm = Regex(
        """\bnot\s+(?:done\s+by\s+)?(?:you|u)\s*\?|\bif\s+(?:this\s+)?(?:was\s+|is\s+)?not\s+(?:done\s+by\s+)?you\b|\b(?:unauthori[sz]ed|suspicious|declined|new\s+device|(?:blocked|locked|suspended|deactivated|dishonou?red|bounced))\b""", opt,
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
                    (alarm.containsMatchIn(body) && accountWords.containsMatchIn(body)) ||
                    (Classifier.classify(address, body) == Category.TRANSACTIONS && isAboutAccount(address, body))
        }
    }

    private fun isAboutAccount(address: String, body: String): Boolean =
        accountWords.containsMatchIn(body) || FinanceParser.parse(address, body) != null || AccountParser.parse(address, body) != null
}

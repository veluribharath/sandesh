package app.sandesh.core

/**
 * Tells an alert about money that has already moved ("Rs.2000 withdrawn from Card x1234") from a
 * text that only talks about money ("Use 482913 to pay Rs 500", "Get Rs 5,00,000 credited today").
 * Footers on real alerts often mention OTPs, offers or "T&C apply", so this decides who wins.
 */
internal object MoneyMoved {
    /** "Rs", "INR" or "₹" before an amount. Some banks write a colon: "Rs:600.00". */
    const val CURRENCY = """(?:rs\.?|inr|₹|(?<![a-z])(?:rs|inr)\s*:)\s*"""

    private const val VERB = """(?:debited|credited|withdrawn|spent|deducted|charged|sent|dr(?=\.?\s+from\b)|cr(?=\.?\s+to\b))"""
    // "paid" counts only next to the amount: "Rs 500 cashback when your bill is paid" is an offer.
    private const val PAID = """(?:\bpaid\s+$CURRENCY\d|$CURRENCY\d[\d,.]*\s+(?:(?:has\s+been|was|is)\s+)?paid\b)"""
    private val moved = Regex("""\b$VERB\b|$PAID""", RegexOption.IGNORE_CASE)
    private val amount = Regex("""$CURRENCY\d|\b(?:debited|credited)\s+(?:by|for|with)\s+\d""", RegexOption.IGNORE_CASE)
    // "to be debited", "will be credited": nothing has moved yet.
    private val notYet = Regex("""\b(?:to|will|shall|can|may|would)\s+be\s+(?:\w+\s+)?$VERB\b""", RegexOption.IGNORE_CASE)
    // "Get Rs 5,00,000 credited to your A/c XX1234": a loan being sold.
    private val pitch = Regex(
        """\bget\s+(?:up\s*to\s+)?(?:an?\s+)?(?:$CURRENCY|loan)|\b(?:instant|pre-?approved)\s+(?:personal\s+)?loan\b|\bloan\s+(?:offer|up\s*to)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val account = Regex(
        """\b(?:a/c|acct|account|card|ac)\s*(?:no\.?|number)?\s*(?:ending\s*(?:with|in)?)?\s*[:.]?\s*[x*.]*\s*\d{3,6}\b""",
        RegexOption.IGNORE_CASE,
    )

    /** An amount and a verb that says it has moved. */
    fun reported(body: String): Boolean =
        moved.containsMatchIn(body) && amount.containsMatchIn(body) && !notYet.containsMatchIn(body)

    /** [reported], on an account or card named by its digits, as banks do, and not a loan advert. */
    fun reportedOnAccount(body: String): Boolean =
        reported(body) && account.containsMatchIn(body) && !pitch.containsMatchIn(body)
}

package app.sandesh.core

/**
 * Tells an alert about money that has already moved ("Rs.2000 withdrawn from Card x1234") from a
 * text that only talks about money ("Use 482913 to pay Rs 500", "Get Rs 5,00,000 credited today").
 * Footers on real alerts often mention OTPs, offers or "T&C apply", so this decides who wins.
 */
internal object MoneyMoved {
    /**
     * "Rs", "INR" or "₹" before an amount. Some banks write a colon: "Rs:600.00". Never the end of
     * another word ("24 hrs. 5000", "offers 5000"), unless a capital shows that a space was left
     * out: "debited forRs.500".
     */
    const val CURRENCY = """(?:(?:(?<![a-z])|(?-i:(?<=[a-z])(?=R[Ss]|INR)))(?:rs\.?|inr)(?:\s*:)?|₹)\s*"""

    /** A card with an offer word in its name: "Cashback SBI Card", "Rewards Credit Card". */
    const val OFFER_CARD = """(?:cashback|rewards?)\s+(?:(?:sbi|hdfc|icici|axis|kotak|hsbc|bank|credit|debit)\s+){0,3}card\b"""

    private const val VERB = """(?:debited|credited|withdrawn|spent|deducted|charged|sent|dr(?=\.?\s+from\b)|cr(?=\.?\s+to\b))"""
    // "paid" counts only next to the amount: "Rs 500 cashback when your bill is paid" is an offer.
    private const val PAID = """(?:\bpaid\s+$CURRENCY\d|$CURRENCY\d[\d,.]*\s+(?:(?:has\s+been|was|is)\s+)?paid\b)"""
    // SBI's "transaction number 5432 for Rs.3000 by SBI Debit Card X1234 done at 12345678".
    // "done" matters: "Use 482913 for transaction number 5432 for Rs.3000" hasn't happened yet.
    private const val SBI_CARD = """\btransaction\s+(?:number|no\.?)\s*\w+\s+for\s+$CURRENCY\d.{0,60}\bdone\s+at\b"""
    private val moved = Regex("""\b$VERB\b|$PAID|$SBI_CARD""", RegexOption.IGNORE_CASE)
    private val amount = Regex("""$CURRENCY\d|\b(?:debited|credited)\s+(?:by|for|with)\s+\d""", RegexOption.IGNORE_CASE)
    // "to be debited", "will be credited": nothing has moved yet.
    private val notYet = Regex("""\b(?:to|will|shall|can|may|would)\s+be\s+(?:\w+\s+)?$VERB\b""", RegexOption.IGNORE_CASE)
    private val loanPitch = Regex(
        """\b(?:get|avail)\s+(?:an?\s+)?loan\b|\b(?:instant|pre-?approved)\s+(?:personal\s+)?loan\b|\bloan\s+(?:offer|up\s*to)\b""",
        RegexOption.IGNORE_CASE,
    )
    // "Get Rs 5,00,000 credited to your A/c XX1234", "Apply now": something being sold.
    // Not "T&C apply for EMI", which is a footer.
    private val offer = Regex(
        """\bget\s+(?:up\s*to\s+)?$CURRENCY|(?<!(?:t&c|t&cs|tnc|terms|conditions|charges)\s)\bapply\s+(?:now|today|here|online|for)\b""",
        RegexOption.IGNORE_CASE,
    )

    // A spend stated as a fact: "Rs 5,000 spent", "debited for Rs 700.00". Banks add offers to these
    // ("Convert to EMI, apply now"), while adverts promise money coming in ("Rs 5,00,000 credited").
    private const val SPENT = """(?:spent|debited|withdrawn|deducted|charged)"""
    private val spend = Regex(
        """$CURRENCY\d[\d,.]*\s+(?:(?:has\s+been|was|is)\s+)?$SPENT\b|\b$SPENT\s+(?:(?:by|for|with)\s+)?$CURRENCY\d""",
        RegexOption.IGNORE_CASE,
    )
    // ...but not as a condition: "when Rs 5,000 is spent", "every Rs 100 spent", "Rs 5,000 spent on Card XX1234?"
    private val condition = Regex("""\b(?:when|if|once|every|each|min(?:imum)?|above|over)\b""", RegexOption.IGNORE_CASE)
    // ...nor as what an offer is for: "Get Rs 500 cashback on Rs 5,000 spent". Real alerts put any
    // offer after the spend.
    private val offerLeadIn = Regex(
        """\b(?:get|earn|win|avail|enjoy|unlock|discount|voucher|flat\s+\d+|(?!$OFFER_CARD)(?:cashback|rewards?))\b|%\s*off\b""",
        RegexOption.IGNORE_CASE,
    )
    private val sentenceEnd = Regex("""[!?]|\.(?=\s|$)""")

    // "Not you?" asks about the spend; it doesn't make the spend a question.
    private val notYou = Regex("""\bnot\s+(?:done\s+by\s+)?(?:you|u)\s*\?""", RegexOption.IGNORE_CASE)

    private fun statesSpend(body: String): Boolean = notYou.replace(body, ". ").let { text ->
        spend.findAll(text).any { m ->
            val before = text.substring(0, m.range.first).split(sentenceEnd).last()
            val end = sentenceEnd.find(text, m.range.last + 1)?.value
            !condition.containsMatchIn(before) && !offerLeadIn.containsMatchIn(before) && end != "?"
        }
    }

    private val account = Regex(
        """\b(?:a/c|acct|account|card|ac)\s*(?:no\.?|number)?\s*(?:ending\s*(?:with|in)?)?\s*[:.]?\s*[x*.]*\s*\d{3,6}\b""",
        RegexOption.IGNORE_CASE,
    )

    /** An amount and a verb that says it has moved. */
    fun reported(body: String): Boolean =
        moved.containsMatchIn(body) && amount.containsMatchIn(body) && !notYet.containsMatchIn(body)

    /** Money that went out, stated as a fact and not as what an offer is for. */
    fun reportedSpend(body: String): Boolean = reported(body) && statesSpend(body)

    /** [reported], on an account or card named by its digits, as banks do, and not an advert. */
    fun reportedOnAccount(body: String): Boolean =
        reported(body) && account.containsMatchIn(body) && !loanPitch.containsMatchIn(body) &&
            (!offer.containsMatchIn(body) || statesSpend(body))
}

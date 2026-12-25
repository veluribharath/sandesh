package app.sandesh.core

/** Money in or out of an account, read from one bank / UPI / card SMS. */
data class Transaction(
    val amount: Double,
    val direction: Direction,
    val account: String?,      // last digits, e.g. "1234"
    val counterparty: String?, // merchant, person or UPI id
    val balance: Double?,      // available balance after this transaction, if the SMS says
    val mode: Mode,
    val bank: String?,         // sender name, e.g. "HDFCBK"
)

/** TRANSFER: money moved between your own accounts, such as paying a credit card bill. */
enum class Direction { DEBIT, CREDIT, TRANSFER }
enum class Mode { UPI, CARD, ATM, NETBANKING, OTHER }

/**
 * Reads bank and UPI SMS like
 *   "Rs.499.00 debited from A/c XX1234 on 03-12-26 to VPA swiggy@icici. UPI Ref 4321. Avl Bal Rs 12,000"
 * Runs entirely on the phone with plain text rules; unknown formats are simply skipped.
 */
object FinanceParser {
    private const val NUM = """(\d[\d,]*(?:\.\d{1,2})?)"""
    private const val CUR = MoneyMoved.CURRENCY
    private val amount = Regex("""$CUR$NUM""", RegexOption.IGNORE_CASE)
    // SBI-style alerts often drop the currency: "A/C X9012 debited by 349.00 on 04Dec26".
    private val verbAmount = Regex("""\b(?:debited|credited)\s+(?:by|for|with)\s+$NUM""", RegexOption.IGNORE_CASE)
    private val debitWords = Regex(
        """\b(debited|spent|paid|withdrawn|sent|deducted|purchase|txn|trxn|transaction of|transaction\s+(?:number|no\.?)\s*\w+\s+for|charged|used|using|debit|dr(?=\.?\s+from\b))\b""",
        RegexOption.IGNORE_CASE,
    )
    private val creditWords = Regex(
        """\b(credited|received|deposited|refunded|refund|reversed|reversal|cashback|thank you for (?:the |your )?payment|credit|cr(?=\.?\s+to\b))\b""",
        RegexOption.IGNORE_CASE,
    )
    // Names that contain "credit"/"debit" but say nothing about the direction of money:
    // "spent on your HDFC Bank Credit Card" is a spend, not a credit. Blanked out
    // (same length, so positions stay put) before looking for debit/credit verbs.
    private val cardWords = Regex(
        """\b(credit\s*card|debit\s*card|cr\.?\s*card|credit\s*limit|avl\.?\s*credit|available\s+credit|credit\s*lmt|${MoneyMoved.OFFER_CARD})\b""",
        RegexOption.IGNORE_CASE,
    )
    // Paying a credit card bill moves money between your own accounts: the bank says
    // "debited towards your Credit Card", the card issuer says "payment received".
    // Counting either side would double-count the card spends, so both are transfers.
    private val cardBillPayment = Regex(
        """\b(towards\s+(?:your\s+)?(?:[a-z]+\s+){0,3}(?:credit\s*card|cc|card)|(?:credit\s*card|cc|card)\s*(?:bill|dues|outstanding)|(?:credit\s*card|cc)\s*(?:bill\s*)?(?:payment|pymt|pmt)|cred\.club|to\s+cred\b)""",
        RegexOption.IGNORE_CASE,
    )
    // "Payment received" says nothing about bills on its own ("payment successful at AMAZON
    // using your Debit Card" is a purchase), so it needs a credit card and no sign of a spend.
    private val paymentReceived = Regex(
        """\b(payment\s+(?:of\s+)?(?:rs\.?|inr|₹)?\s*[\d,.]+\s+(?:has\s+been\s+|is\s+|was\s+)?(?:received|credited|processed|successful)|received\s+(?:a\s+|your\s+)?payment|thank you for (?:the |your )?payment)""",
        RegexOption.IGNORE_CASE,
    )
    private val creditCardContext = Regex("""\b(credit\s*card|cc|amex|american\s+express)\b""", RegexOption.IGNORE_CASE)
    // "at SWIGGY" is a spend; "at 10:30 AM" or "at HDFC Bank" (in a bill-payment receipt) is not.
    private val spendSigns = Regex(
        """\b(spent|using|used|purchase|debit\s*card|at(?=\s+(?!(?:hdfc|icici|sbi|axis|kotak|amex|american|your|the|our)\b)[a-z]))\b""",
        RegexOption.IGNORE_CASE,
    )
    private val refundWords = Regex("""\b(refund|refunded|reversal|reversed|cashback)\b""", RegexOption.IGNORE_CASE)

    private fun isCardBillPayment(body: String): Boolean {
        if (refundWords.containsMatchIn(body)) return false
        if (cardBillPayment.containsMatchIn(body)) return true
        return paymentReceived.containsMatchIn(body) && creditCardContext.containsMatchIn(body) &&
            !spendSigns.containsMatchIn(body)
    }
    private val notATransaction = Regex(
        // "has requested Rs 300" / "collect request" are UPI asks, not money moved. A bare
        // "request" is fine: alerts often say "if you did not request this transaction".
        // EPFO passbook SMS quote a PF balance and contribution: not money in a bank account.
        """\b(otp|passbook\s+balance|epfo?|provident fund|will be debited|will be credited|is due|due on|due date|has requested|is requesting|requested (?:rs|inr|₹)|collect request|payment request|money request|pre-?approved|loan offer)\b""",
        RegexOption.IGNORE_CASE,
    )
    // Usually an advert, but real alerts say "T&C apply" or "eligible for EMI" too, so these
    // only count when the SMS doesn't report money moving on a numbered account or card.
    private val advertWords = Regex("""\b(eligible|apply)\b""", RegexOption.IGNORE_CASE)
    private const val CREDENTIAL = """(?:otp|(?:(?:upi|atm|card)\s+)?m?pin|cvv|password)"""
    private val shareWarning = Regex(
        """\b(?:never|do\s*not|don'?t|pls\s+do\s*not|please\s+do\s*not)\s+(?:share|disclose|tell)\s+(?:your\s+|the\s+|any\s+)?$CREDENTIAL(?:\s*(?:[/,&]\s*(?:or\b|and\b)?|\bor\b|\band\b)\s*(?:your\s+)?$CREDENTIAL)*""",
        RegexOption.IGNORE_CASE,
    )
    // Statement and bill notices quote amounts that haven't moved. A payment confirmation
    // may still mention them ("payment of Rs 5,000 received towards your card statement").
    private val billNotice = Regex("""\b(minimum amount|min\.? amt|bill generated|statement)\b""", RegexOption.IGNORE_CASE)
    // Money that never moved: "Transaction of Rs 499 at SWIGGY failed", or a payment the bank
    // stopped: "transaction of INR 37.93 has been withheld due to security reasons".
    private val failedWords = Regex(
        """\b(failed|failure|declined|unsuccessful|not successful|rejected|cancell?ed|withheld|on\s+hold|insufficient|could not be (?:processed|completed)|was not (?:processed|completed))\b""",
        RegexOption.IGNORE_CASE,
    )
    // ...unless the SMS reports the money coming back: "Rs 499 for the failed txn has been refunded".
    private val moneyBack = Regex(
        """\b(?:(?:has|have|is|was)\s+(?:been\s+)?(?:successfully\s+)?|successfully\s+)(refunded|reversed|credited)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val account = Regex(
        """(?:a/c|acct|account|card|ac)\s*(?:no\.?|number)?\s*(?:ending\s*(?:with|in)?)?\s*[:.]?\s*[x*.]*\s*(\d{3,6})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val balance = Regex(
        """(?:avl\.?\s*bal(?:ance)?|available\s+bal(?:ance)?|avbl\s*bal|a/c\s+bal(?:ance)?|\bbal(?:ance)?)\s*(?:is|:|-)?\s*(?:$CUR)?(-?\d[\d,]*(?:\.\d{1,2})?)""",
        RegexOption.IGNORE_CASE,
    )
    // A card's remaining limit is not money spent: "Avl Limit: INR 9,38,985.26".
    private val limit = Regex(
        """(?:av(?:ai)?l(?:able)?\.?\s*(?:credit\s*)?(?:cr\.?\s*)?l(?:i)?mi?t|credit\s*l(?:i)?mi?t|limit\s+available)\s*(?:is|:|-)?\s*(?:$CUR)?(\d[\d,]*(?:\.\d{1,2})?)""",
        RegexOption.IGNORE_CASE,
    )
    // A spend in another currency ("USD 19.81 spent"): amounts are rupees everywhere else in
    // the app, so it's left out rather than shown as some other rupee figure in the SMS.
    private val foreignAmount = Regex(
        """\b(?:usd|eur|gbp|aed|sgd|aud|cad|jpy|chf|sar|qar|kwd|omr|bhd|thb|myr|hkd|nzd|cny|lkr|npr)\s*\d|\$\s*\d""",
        RegexOption.IGNORE_CASE,
    )
    private val netbanking = Regex("""\b(neft|imps|rtgs|net ?banking)\b""", RegexOption.IGNORE_CASE)
    private val vpa = Regex("""\b([a-z0-9._-]{2,}@[a-z]{2,})\b""", RegexOption.IGNORE_CASE)
    private val counterpartyAfter = Regex(
        """\b(?:at|to|towards|from|by|trf to|transfer to|paid to|info:?)\s+(?:vpa\s+|merchant\s+)?([A-Za-z][A-Za-z0-9&.' _-]{1,38}?)(?=\s+(?:on|ref|refno|ref\.?\s*no|via|upi|avl|bal|for|from|thru|using|dated|at|is|has|was)\b|[.,;(]|\s*$)""",
        RegexOption.IGNORE_CASE,
    )
    // "from ICICI Bank Acct XX7788" or "HDFC Bank Card x1234" names your own account, not who was paid.
    private val accountRef = Regex("""\b(a/c|acct|account|ac)\b|\bx{2,}\d|\bcard\s+(?:no\.?\s*)?[x*]*\d{3,}""", RegexOption.IGNORE_CASE)
    private val ignoreCounterparty = Regex("""^(a/c|acct|account|card|your|you|xx|rs|inr|bank|beneficiary|block)\b|\b(?:debit|credit)\s+card\b""", RegexOption.IGNORE_CASE)

    fun parse(address: String, body: String): Transaction? {
        if (Region.isUs) return null // the US edition has no Finance
        // Bank alerts end with "Never share your OTP/PIN with anyone": a warning, not an OTP.
        if (notATransaction.containsMatchIn(FooterStripper.stripShareWarnings(body))) return null
        if (advertWords.containsMatchIn(body) && !MoneyMoved.reportedOnAccount(body)) return null
        if (billNotice.containsMatchIn(body) && !paymentReceived.containsMatchIn(body)) return null
        val failed = failedWords.containsMatchIn(body)
        if (failed && !moneyBack.containsMatchIn(body)) return null
        // The transaction amount: a Rs/INR figure that isn't the balance, else "debited by 349.00".
        // (Checking the balance first matters when only the balance carries a currency sign.)
        val balances = balance.findAll(body).toList()
        val notSpent = balances + limit.findAll(body)
        val txnAmount = amount.findAll(body).firstOrNull { m -> notSpent.none { b -> m.range.first in b.range } }
            ?: verbAmount.find(body)
            ?: return null
        // A foreign-currency figure before the rupee one is the real amount; we can't show it in rupees.
        foreignAmount.find(body)?.let { f -> if (f.range.first < txnAmount.range.first) return null }
        val verbs = cardWords.replace(body) { " ".repeat(it.value.length) }
        val debit = debitWords.find(verbs)
        val credit = creditWords.find(verbs)
        val direction = when {
            debit == null && credit == null -> return null
            credit == null -> Direction.DEBIT
            debit == null -> Direction.CREDIT
            // "debited from your a/c ... and credited to X" is a debit: the first verb wins.
            debit.range.first < credit.range.first -> Direction.DEBIT
            else -> Direction.CREDIT
        }.let { d ->
            when {
                isCardBillPayment(body) -> Direction.TRANSFER
                // A failed payment's refund: money back in, whatever verb came first.
                failed -> Direction.CREDIT
                else -> d
            }
        }

        val lower = body.lowercase()
        val mode = when {
            "upi" in lower || vpa.containsMatchIn(body) -> Mode.UPI
            "atm" in lower || "withdrawn" in lower -> Mode.ATM
            "card" in lower -> Mode.CARD
            netbanking.containsMatchIn(lower) -> Mode.NETBANKING
            else -> Mode.OTHER
        }

        val bal = balances.lastOrNull()?.groupValues?.get(1)?.let(::toNumber)

        return Transaction(
            amount = toNumber(txnAmount.groupValues[1]) ?: return null,
            direction = direction,
            account = account.find(body)?.groupValues?.get(1),
            counterparty = counterparty(body),
            balance = bal,
            mode = mode,
            bank = SenderParser.parse(address).entity,
        )
    }

    private fun counterparty(body: String): String? {
        vpa.find(body)?.let { return it.groupValues[1].lowercase() }
        return counterpartyAfter.findAll(body)
            .map { it.groupValues[1].trim() }
            .firstOrNull { it.length >= 2 && !ignoreCounterparty.containsMatchIn(it) && !accountRef.containsMatchIn(it) && it.any(Char::isLetter) }
    }

    private fun toNumber(s: String): Double? = s.replace(",", "").toDoubleOrNull()
}

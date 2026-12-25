package app.sandesh.core

enum class AccountKind { BANK, CARD, WALLET }

/**
 * What one bank, card or wallet SMS says about an account: which one it is (issuer
 * and last digits) and any balance, card limit or amount due it mentions.
 */
data class AccountUpdate(
    val kind: AccountKind,
    val issuer: String,        // sender entity, e.g. "HDFCBK"
    val last4: String?,        // last digits of the account or card
    val balance: Double? = null,
    val availableLimit: Double? = null,
    val totalDue: Double? = null,
    val dueDate: String? = null,
) {
    /** Accounts are told apart by kind, issuer family and last digits. */
    val key: String get() = "$kind|${issuerFamily(issuer)}|${last4.orEmpty()}"

    companion object {
        /** "SBIINB", "SBIUPI" and "CBSSBI" are the same bank. */
        fun issuerFamily(entity: String): String = SenderNames.friendly(entity)
            .removeSuffix(" UPI").removeSuffix(" ATM").removeSuffix(" Card").removeSuffix(" Bank Card")
    }
}

object AccountParser {
    private const val NUM = """(\d[\d,]*(?:\.\d{1,2})?)"""
    private const val CUR = """(?:rs\.?|inr|₹)\s*"""

    private val wallets = setOf("PHONPE", "PAYTM", "PYTMWL", "AMAZNP", "AMZPAY", "MOBIKW", "FRECHG", "JIOMNY", "OLAMNY", "AIRTEL")
    private val creditCard = Regex("""\b(credit\s*card|cc\s+(?:no|xx|ending)|amex|american\s+express|avl\.?\s*(?:credit\s*)?l(?:i)?mi?t|available\s+(?:credit\s+)?limit|total\s+(?:amount\s+)?due|min(?:imum)?\.?\s+(?:amount\s+)?due)\b""", RegexOption.IGNORE_CASE)
    private val cardIssuerHeader = Regex("""(CRD|CARD|CC)$""")
    private val wallet = Regex("""\bwallet\b""", RegexOption.IGNORE_CASE)
    // Telecom headers that also run a wallet or payments bank send far more plan updates
    // ("data bal 1.5 GB", "talktime balance 25") than money updates.
    private val telecoms = setOf("AIRTEL")
    private val moneyWords = Regex("""\b(wallet|airtel money|payments?\s+bank|added|debited|credited|paid|received)\b""", RegexOption.IGNORE_CASE)
    private val planWords = Regex("""\b(\d+(?:\.\d+)?\s*(?:gb|mb)|data|talk\s*time|validity|sms(?:es)?\s+left|recharge|pack)\b""", RegexOption.IGNORE_CASE)

    private val accountDigits = Regex(
        """(?:a/c|acct|account|ac)\s*(?:no\.?|number)?\s*(?:ending\s*(?:with|in)?)?\s*[:.]?\s*[x*.]*\s*(\d{3,6})\b""", RegexOption.IGNORE_CASE,
    )
    private val cardDigits = Regex(
        """(?:card|cc)\s*(?:no\.?|number)?\s*(?:ending\s*(?:with|in)?)?\s*[:.]?\s*[x*.]*\s*(\d{4})\b""", RegexOption.IGNORE_CASE,
    )
    private val balance = Regex(
        """(?:avl\.?\s*bal(?:ance)?|available\s+bal(?:ance)?|avbl\.?\s*bal|a/c\s+bal(?:ance)?|clear\s+bal|\bbal(?:ance)?)\s*(?:is|:|-|of)?\s*(?:$CUR)?$NUM""",
        RegexOption.IGNORE_CASE,
    )
    private val limit = Regex("""(?:avl\.?\s*(?:credit\s*)?l(?:i)?mi?t|available\s+(?:credit\s+)?limit)\s*(?:is|:|-|of)?\s*(?:$CUR)?$NUM""", RegexOption.IGNORE_CASE)
    private val due = Regex("""(?:total\s+(?:amount\s+)?due|total\s+outstanding|outstanding(?:\s+amount)?|amt\s+due)\s*(?:is|:|-|of)?\s*(?:$CUR)?$NUM""", RegexOption.IGNORE_CASE)
    // "Due date 15-12-26", "due by 15 Dec 2026", "Pay by 15/12/2026", "payable by 15th Dec".
    private val dueDate = Regex(
        """\b(?:due\s+(?:date|on|by)|pay(?:ment)?\s+(?:due\s+)?(?:by|before)|payable\s+(?:by|before|on\s+or\s+before))\s*(?:is|:|-)?\s*(\d{1,2}(?:st|nd|rd|th)?[-/ ](?:\d{1,2}|[A-Za-z]{3,9})(?:[-/ ,]*\d{2,4})?)""",
        RegexOption.IGNORE_CASE,
    )

    /** Returns null when the SMS doesn't name an account we can recognise. */
    fun parse(address: String, body: String): AccountUpdate? {
        if (Region.isUs) return null // the US edition has no Finance
        val entity = SenderParser.parse(address).entity ?: return null
        if (OtpExtractor.looksLikeOtp(body)) return null
        if (entity in telecoms && !moneyWords.containsMatchIn(body)) return null
        val kind = when {
            entity in wallets || (wallet.containsMatchIn(body) && accountDigits.find(body) == null) -> AccountKind.WALLET
            creditCard.containsMatchIn(body) || cardIssuerHeader.containsMatchIn(entity) -> AccountKind.CARD
            else -> AccountKind.BANK
        }
        fun num(r: Regex) = r.find(body)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
        return when (kind) {
            AccountKind.CARD -> {
                val digits = cardDigits.find(body)?.groupValues?.get(1) ?: accountDigits.find(body)?.groupValues?.get(1)
                val lim = num(limit)
                val total = num(due)
                if (digits == null && lim == null && total == null) return null
                AccountUpdate(kind, entity, digits?.takeLast(4), availableLimit = lim, totalDue = total,
                    dueDate = dueDate.find(body)?.groupValues?.get(1)?.trim())
            }
            AccountKind.BANK -> {
                // A debit card number isn't the account number, so only "A/c" digits name a bank account.
                val digits = accountDigits.find(body)?.groupValues?.get(1)
                    ?: return null
                AccountUpdate(kind, entity, digits.takeLast(4), balance = num(balance))
            }
            AccountKind.WALLET -> {
                if (planWords.containsMatchIn(body) && !wallet.containsMatchIn(body)) return null
                AccountUpdate(kind, entity, null, balance = num(balance))
            }
        }
    }
}

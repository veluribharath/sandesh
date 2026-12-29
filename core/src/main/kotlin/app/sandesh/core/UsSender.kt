package app.sandesh.core

/**
 * Who sent a US text, judged from the sender field.
 *
 * The US has no registered name headers. Large companies text from 5–6 digit short codes, which
 * carriers vet, so those are trusted most. Smaller businesses text from toll-free or ordinary
 * 10-digit numbers, which look just like a person's, so the words have to tell them apart.
 */
internal enum class UsSender {
    /** A 3–6 digit carrier-vetted code ("24273"), or an RCS-verified brand. */
    TRUSTED,
    /** A name instead of a number ("USPS", "NY-DMV"). The US has no register of these, so anyone can type one. */
    NAME,
    /** 800, 888, 877... Always a business, but anyone can rent one. */
    TOLL_FREE,
    /** An ordinary US number: a person, or a small business. */
    NUMBER,
    /** A number from another country. */
    FOREIGN,
    /** An email address (a text sent through a mail gateway) or anything unreadable. */
    OTHER,
    /** Several people in one chat. */
    GROUP;

    companion object {
        private val tollFree = setOf("800", "888", "877", "866", "855", "844", "833", "822")

        fun of(address: String): UsSender {
            val raw = address.trim()
            if (',' in raw) return GROUP
            when (val s = SenderParser.parse(raw)) {
                is Sender.Business -> return NAME
                is Sender.Agent -> return if (s.verified) TRUSTED else OTHER
                else -> Unit
            }
            if (raw.any { it.isLetter() } || '@' in raw) return OTHER
            val digits = raw.filter { it.isDigit() }
            val national = if (digits.length == 11 && digits[0] == '1') digits.drop(1) else digits
            return when {
                digits.length in 3..6 -> TRUSTED
                national.length == 10 && (!raw.startsWith("+") || raw.startsWith("+1")) ->
                    if (national.take(3) in tollFree) TOLL_FREE else NUMBER
                digits.length >= 10 -> FOREIGN
                else -> OTHER
            }
        }
    }
}

/** Names for well-known US short codes, so a chat reads "Chase" instead of "24273". */
object UsShortCodes {
    // Only codes that two public directories agree on, or that spell the brand on a phone keypad
    // (872265 = USBANK). Codes shared by several companies (22395, 32858, 767666) are left out:
    // a wrong name is worse than a number.
    private val banks: Map<String, String> = buildMap {
        fun add(name: String, vararg codes: String) = codes.forEach { put(it, name) }
        add("Chase", "24273", "28107", "36640", "72166", "242733", "60969", "652056", "301528", "64840", "870473", "55985", "35603", "24546", "23175")
        add("Wells Fargo", "93557")
        add("Bank of America", "692632", "73981", "53849")
        add("Capital One", "227898", "227767", "227373", "61869")
        add("PNC Bank", "762265", "762273", "76200", "76201", "76205", "94387", "90742", "762729")
        add("Truist", "878478", "878476", "878477")
        add("U.S. Bank", "872265")
        add("Navy Federal", "20270", "33748", "35038", "21398", "73949", "24149", "68678")
        add("USAA", "698722", "868722", "878722")
        add("KeyBank", "70378", "65076", "72678", "22654")
        add("Discover", "347268")
        add("Fidelity", "36726")
        add("PayPal", "72975")
    }
    private val others: Map<String, String> = buildMap {
        fun add(name: String, vararg codes: String) = codes.forEach { put(it, name) }
        add("Amazon", "262966")
        add("USPS", "28777")
        add("CVS Pharmacy", "898287")
        add("Walgreens", "21525")
        add("Walmart", "61746", "85166")
        add("Target", "827438")
        add("Home Depot", "433768")
        add("Kroger", "53744")
        add("Domino's", "88607")
        add("United Airlines", "26266")
        add("Xfinity", "266278")
        add("State Farm", "78836")
        add("Microsoft", "51789", "26096", "97671", "99399", "87892", "69829", "69525")
        add("Facebook", "32665")
        add("Veterans Affairs", "53079")
        add("ParentSquare", "66458")
    }

    fun nameOf(address: String): String? = address.trim().let { banks[it] ?: others[it] }

    fun isBank(address: String): Boolean = address.trim() in banks
}

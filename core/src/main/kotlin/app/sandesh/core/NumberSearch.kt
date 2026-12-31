package app.sandesh.core

/**
 * Makes search treat 45000 and 45,000 as the same amount, and 98111 11111 and +919811111111 as
 * the same phone number. Everything is worked out from the search text, so the search index
 * needs no extra data and no rebuild.
 */
object NumberSearch {
    /**
     * A whole number in a search. Below 4 digits there are no commas to worry about; above 9
     * it is a phone number or a reference, not an amount.
     */
    class Amount internal constructor(val digits: String, private val typedWithCommas: Boolean) {
        /** 145000 as 1,45,000 (Indian) and 145,000 (Western); just one entry when they agree. */
        val grouped: List<String> = listOf(indian(digits), western(digits)).distinct()

        // Digits typed without commas may still be being typed, so 450 goes on finding 45000.
        private val plainEnd = if (typedWithCommas) """(?!\d)""" else ""
        private val pattern = Regex(
            """(?<![\p{L}\p{N}])(?:rs|inr)?$digits$plainEnd|""" +
                // Not the tail of 1,45,000 nor the start of 45,000,000.
                """(?<!\d)(?<!\d,)(?:${grouped.joinToString("|")})(?!\d)(?!,\d{3})""",
            RegexOption.IGNORE_CASE,
        )

        fun isIn(text: String) = pattern.containsMatchIn(text)

        /** Where the digits are, for highlighting. */
        internal fun ranges(text: String): List<IntRange> = pattern.findAll(text).map { m ->
            val letters = m.value.indexOfFirst { it.isDigit() }
            m.range.first + letters..m.range.last
        }.toList()

        /**
         * An FTS4 query for the texts that might have this amount; check them with [isIn].
         * The index splits words at commas, so 45,000 is stored as "45" then "000", and
         * Rs45,000 as "rs45" then "000".
         */
        fun ftsCandidates(): String {
            val star = if (typedWithCommas) "" else "*"
            return listOf("", "rs", "inr").flatMap { currency ->
                listOf("$currency$digits$star") + grouped.map { "\"$currency${it.replace(',', ' ')}\"" }
            }.joinToString(" OR ")
        }
    }

    // "rs45000" typed as one word is an amount too; any other letters make it a code.
    private val AMOUNT = Regex(
        """(?<![\p{L}\p{N}]|\d,)(rs|inr)?([1-9][0-9]{3,8}|[1-9][0-9]{0,2}(?:,[0-9]{2,3})*,[0-9]{3})(?![\p{L}\p{N}]|,\d)""",
        RegexOption.IGNORE_CASE,
    )

    private fun amountOf(match: MatchResult): Amount? {
        val typed = match.groupValues[2]
        val digits = typed.replace(",", "")
        if (digits.length !in 4..9) return null
        val commas = ',' in typed
        // 12,34,567 is a number; 12,345,67,890 is a list or a slip, so take it as typed.
        if (commas && typed != indian(digits) && typed != western(digits)) return null
        return Amount(digits, commas)
    }

    /** The amounts in [query], and what is left of it without them. */
    fun split(query: String): Pair<List<Amount>, String> {
        val amounts = ArrayList<Amount>()
        val rest = AMOUNT.replace(query) { m ->
            val amount = amountOf(m) ?: return@replace m.value
            amounts += amount
            " " + m.groupValues[1] + " "
        }
        // A comma after an amount only ends it, as in "45,000," or "45,000, 10,000".
        return amounts to if (amounts.isEmpty()) rest.trim() else rest.trim { it.isWhitespace() || it == ',' }
    }

    /** [query] as typed, then with its amounts written plain, in Indian and in Western groups. */
    fun spellings(query: String): List<String> {
        fun with(write: (String) -> String) = AMOUNT.replace(query) { m ->
            amountOf(m)?.let { m.groupValues[1] + write(it.digits) } ?: m.value
        }
        return listOf(query, with { it }, with(::indian), with(::western)).distinct()
    }

    /** The parts of [text] that [query] found: the words as typed, or else its amounts. */
    fun matches(text: String, query: String): List<IntRange> {
        if (query.isBlank()) return emptyList()
        val q = query.trim()
        val (amounts, rest) = split(q)
        val found = if (rest.isEmpty() && amounts.size == 1) emptyList() else asTyped(text, q)
        return found.ifEmpty { amounts.flatMap { it.ranges(text) } }.distinct().sortedBy { it.first }
    }

    /** Whether [text] has [query] as typed, symbols and all, with its amounts in any grouping. */
    fun hasAsTyped(text: String, query: String): Boolean = asTyped(text, query.trim()).isNotEmpty()

    private val moreBefore = Regex("""\d,?$""")
    private val moreAfter = Regex("""^,\d{3}""")

    private fun asTyped(text: String, q: String): List<IntRange> {
        val amounts = AMOUNT.findAll(q).filter { amountOf(it) != null }.toList()
        // An amount at either edge must be the whole amount: 45,000.00 is not in 1,45,000.00, nor
        // \u20B945,000 in \u20B945,000,000. (Inside the query, the characters around it see to that.)
        val startsWithAmount = amounts.firstOrNull()?.let { it.range.first == 0 && it.groupValues[1].isEmpty() } == true
        val endsWithAmount = amounts.lastOrNull()?.range?.last == q.lastIndex
        val typedComplete = endsWithAmount && ',' in amounts.last().groupValues[2]
        val found = ArrayList<IntRange>()
        for (spelling in spellings(q)) {
            // Digits typed without commas may still be being typed, as in [Amount].
            val complete = typedComplete || ',' in spelling.takeLastWhile { it.isDigit() || it == ',' }
            var i = text.indexOf(spelling, ignoreCase = true)
            while (i >= 0) {
                val end = i + spelling.length
                val cut = startsWithAmount && moreBefore.containsMatchIn(text.substring(maxOf(0, i - 2), i)) ||
                    endsWithAmount && complete && text.getOrNull(end)?.isDigit() == true ||
                    endsWithAmount && moreAfter.containsMatchIn(text.substring(end, minOf(text.length, end + 4)))
                if (!cut) found += i until end
                i = text.indexOf(spelling, end, ignoreCase = true)
            }
        }
        return found
    }

    /**
     * Whether [query] is (the start of) the phone number [address], with or without the country
     * code, a leading 0, spaces or dashes on either side. So are its last four digits or more, which
     * is how people tend to remember a number. Digits from the middle count only from six on, so
     * that searching an amount doesn't bring up unrelated people.
     */
    fun isPhone(query: String, address: String): Boolean {
        val typed = phoneDigits(query) ?: return false
        val number = phoneDigits(address) ?: return false
        if (typed.length < 3) return false
        val local = number.takeLast(LOCAL_DIGITS)
        val start = typed.trimStart('0').ifEmpty { typed }
        if (typed.length > LOCAL_DIGITS && number.length >= LOCAL_DIGITS && typed.takeLast(LOCAL_DIGITS) == local) return true
        // A country code typed first: "+91 98111 1111" is one digit short of the whole number, which
        // may be saved without its code. With no "+" or "00" it could be an amount, so wait for six digits.
        val withCode = '+' in query || typed.startsWith("00")
        if (withCode && start.length >= 4 || start.length >= 6) {
            if (number.startsWith(start)) return true
            if (withCode && number.trimStart('0').length == LOCAL_DIGITS && (1..3).any { start.length - it >= 6 && local.startsWith(start.drop(it)) }) return true
        }
        if (typed.length > LOCAL_DIGITS) return false
        return local.startsWith(start) || (typed.length >= 4 && number.endsWith(typed)) || (typed.length >= 6 && typed in number)
    }

    /** Whether [address] is a number rather than a name such as AX-HDFCBK-S, so [isPhone] decides. */
    fun isPhoneAddress(address: String): Boolean = phoneDigits(address) != null

    /**
     * Whether [query] is in the [name] shown for a chat. A sender who isn't saved is shown by
     * number, and there [isPhone] decides, or searching an amount would bring up strangers.
     */
    fun inName(query: String, name: String): Boolean =
        if (query.any { it.isLetter() }) name.contains(query, ignoreCase = true)
        else name.split(", ").any { !isPhoneAddress(it) && it.contains(query, ignoreCase = true) }

    /** The digits of a phone number, or null when [text] is something else, like AX-HDFCBK or 45,000. */
    private fun phoneDigits(text: String): String? =
        if (text.any { it !in '0'..'9' && it !in "+()" && !isPhoneSpacing(it) }) null
        else text.filter { it in '0'..'9' }.ifEmpty { null }

    // Numbers copied from Contacts or WhatsApp have no-break spaces, long dashes and invisible
    // text-direction marks in them.
    private fun isPhoneSpacing(c: Char): Boolean = c.isWhitespace() || when (c.category) {
        CharCategory.SPACE_SEPARATOR, CharCategory.DASH_PUNCTUATION, CharCategory.FORMAT -> true
        else -> false
    }

    private const val LOCAL_DIGITS = 10

    private fun western(digits: String) = digits.reversed().chunked(3).joinToString(",").reversed()

    private fun indian(digits: String): String {
        val head = digits.dropLast(3)
        return if (head.isEmpty()) digits
        else head.reversed().chunked(2).joinToString(",").reversed() + "," + digits.takeLast(3)
    }
}

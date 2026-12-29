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
        """(?<![\p{L}\p{N},])(rs|inr)?([1-9][0-9]{3,8}|[1-9][0-9]{0,2}(?:,[0-9]{2,3})*,[0-9]{3})(?![\p{L}\p{N},])""",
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
        return amounts to rest.trim()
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
        val found = ArrayList<IntRange>()
        for (spelling in spellings(q)) {
            var i = text.indexOf(spelling, ignoreCase = true)
            while (i >= 0) {
                found += i until i + spelling.length
                i = text.indexOf(spelling, i + spelling.length, ignoreCase = true)
            }
        }
        val (amounts, rest) = split(q)
        if (rest.isEmpty() && amounts.size == 1) return amounts[0].ranges(text).ifEmpty { found.sortedBy { it.first } }
        return found.ifEmpty { amounts.flatMap { it.ranges(text) } }.sortedBy { it.first }
    }

    /**
     * Whether [query] is (the start of) the phone number [address], with or without the country
     * code, a leading 0, spaces or dashes on either side. Digits from the middle of the number
     * count only from six on, so that searching an amount doesn't bring up unrelated people.
     */
    fun isPhone(query: String, address: String): Boolean {
        val typed = phoneDigits(query) ?: return false
        val number = phoneDigits(address) ?: return false
        if (typed.length < 3) return false
        val local = number.takeLast(LOCAL_DIGITS)
        if (typed.length > LOCAL_DIGITS && number.length >= LOCAL_DIGITS) return typed.takeLast(LOCAL_DIGITS) == local
        return local.startsWith(typed.trimStart('0').ifEmpty { typed }) || (typed.length >= 6 && typed in number)
    }

    /** The digits of a phone number, or null when [text] is something else, like AX-HDFCBK or 45,000. */
    private fun phoneDigits(text: String): String? =
        if (text.any { it !in '0'..'9' && it !in "+-() " }) null
        else text.filter { it in '0'..'9' }.ifEmpty { null }

    private const val LOCAL_DIGITS = 10

    private fun western(digits: String) = digits.reversed().chunked(3).joinToString(",").reversed()

    private fun indian(digits: String): String {
        val head = digits.dropLast(3)
        return if (head.isEmpty()) digits
        else head.reversed().chunked(2).joinToString(",").reversed() + "," + digits.takeLast(3)
    }
}

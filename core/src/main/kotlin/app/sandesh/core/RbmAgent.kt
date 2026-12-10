package app.sandesh.core

/**
 * RCS business chats ("RCS Business Messaging", RBM) from brands such as BigBasket or AJIO.
 *
 * Google Messages saves them in Android's shared message database like an MMS, but their
 * sender isn't a phone number or an SMS header: it's the brand's RBM agent id, such as
 * `bigbasket_xjb58qp_agent@rbm.goog`, written in lowercase base32 with no padding
 * (`mjuwoytbonvwk5c7…`). Shown as is, that's gibberish. This turns it back into the agent
 * id and a readable brand name ("BigBasket").
 */
object RbmAgent {
    const val DOMAIN = "@rbm.goog"
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"
    private val base32 = Regex("""^[a-z2-7]{16,}$""")
    // With the RBM domain, any agent id counts (vanity ids like "hdfcbank@rbm.goog" too).
    private val withDomain = Regex("""^[a-z0-9][a-z0-9_.\-]*@rbm\.goog$""")
    // Without it, only the usual "<brand>_<random>_agent" shape, so a sender that merely
    // decodes to text isn't taken for a brand.
    private val bare = Regex("""^[a-z0-9][a-z0-9_.\-]*_agent$""")
    private val vowels = Regex("""[aeiou]""")
    private val consonantRun = Regex("""[b-df-hj-np-tv-z]{4,}""")

    /** Names that don't read right with only a capital first letter. */
    private val words = mapOf(
        "bigbasket" to "BigBasket", "phonepe" to "PhonePe", "paytm" to "Paytm", "ajio" to "AJIO",
        "hdfc" to "HDFC", "icici" to "ICICI", "sbi" to "SBI", "idfc" to "IDFC", "hsbc" to "HSBC",
        "pnb" to "PNB", "lic" to "LIC", "irctc" to "IRCTC", "upi" to "UPI", "emi" to "EMI", "kfc" to "KFC",
        "jiomart" to "JioMart", "makemytrip" to "MakeMyTrip", "bookmyshow" to "BookMyShow",
        "tatacliq" to "Tata CLiQ", "1mg" to "1mg", "dmart" to "DMart", "olx" to "OLX", "bsnl" to "BSNL",
        "hdfcbank" to "HDFC Bank", "icicibank" to "ICICI Bank", "axisbank" to "Axis Bank",
    )

    /** The agent id hidden in [address], or null when it isn't an RCS business sender. */
    fun agentId(address: String): String? {
        val raw = address.trim().lowercase()
        if (raw.endsWith(DOMAIN)) {
            if (withDomain.matches(raw)) return raw
            // Base32 local part with the RBM domain written out.
            return decoded(raw.removeSuffix(DOMAIN))?.let { if ('@' in it) it.takeIf(withDomain::matches) else "$it$DOMAIN".takeIf(withDomain::matches) }
        }
        // Any other domain is an email address, not an RCS agent.
        if ('@' in raw) return null
        return decoded(raw)?.takeIf { withDomain.matches(it) || bare.matches(it) }
    }

    /**
     * True only when the id carries Google's RBM domain: Google verifies those brands, so they
     * may be held to the same bar as registered SMS headers. A bare decoded id isn't proof.
     */
    fun isVerified(agentId: String): Boolean = agentId.endsWith(DOMAIN)

    /** "bigbasket_xjb58qp_agent@rbm.goog" → "BigBasket"; null when [address] isn't an agent. */
    fun name(address: String): String? = agentId(address)?.let(::nameOf)

    internal fun nameOf(id: String): String {
        var parts = id.substringBefore('@').split('_', '-', '.').filter { it.isNotEmpty() }
        // Agent ids usually end in "_<random letters>_agent": neither is part of the brand's name.
        // Only drop the word before "agent" when it looks random, so "google_pay_agent" stays "Google Pay".
        if (parts.size > 1 && parts.last() == "agent") {
            parts = parts.dropLast(1)
            if (parts.size > 1 && looksRandom(parts.last())) parts = parts.dropLast(1)
        }
        return parts.joinToString(" ") { w -> words[w] ?: w.replaceFirstChar { it.uppercaseChar() } }
    }

    /** "xjb58qp", "pfqlz3", "anhrcswp" look random; "bank", "pay", "credit", "india" don't. */
    internal fun looksRandom(word: String): Boolean =
        word !in words && (word.any { it.isDigit() } || !vowels.containsMatchIn(word) || consonantRun.containsMatchIn(word))

    private fun decoded(local: String): String? {
        val text = local.trimEnd('=')
        return if (base32.matches(text)) decode(text) else null
    }

    /**
     * Lowercase RFC 4648 base32 without padding; null unless it decodes to plain text.
     * Bits left over at the end (fewer than 8) are padding and are ignored.
     */
    internal fun decode(text: String): String? {
        val out = StringBuilder()
        var buffer = 0
        var bits = 0
        for (ch in text) {
            val v = ALPHABET.indexOf(ch)
            if (v < 0) return null
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                bits -= 8
                val b = (buffer shr bits) and 0xFF
                if (b < 0x20 || b > 0x7E) return null
                out.append(b.toChar())
            }
        }
        return out.toString()
    }
}

/**
 * Text inside an RCS rich card (title, description, plain text), from the JSON a business
 * chat may be stored with. Suggested replies and actions are skipped, and a carousel is cut
 * short so it can't flood a bubble. Needs no JSON library.
 */
object RichCardText {
    private const val MAX_LINES = 6
    private const val MAX_CHARS = 600
    private val field = Regex(""""(title|description|text)"\s*:\s*"((?:[^"\\]|\\.)*)"""")
    private val suggestionsKey = Regex(""""(suggestions|suggestedActions|suggestedReplies)"\s*:\s*""")

    fun extract(json: String): String {
        val lines = field.findAll(withoutSuggestions(json)).map { unescape(it.groupValues[2]).trim() }
            .filter { it.isNotEmpty() }.distinct().take(MAX_LINES).toList()
        val text = lines.joinToString("\n")
        return if (text.length > MAX_CHARS) text.take(MAX_CHARS).trimEnd() + "…" else text
    }

    /** Drops every "suggestions": [...] value (buttons such as "STOP" or a calendar event). */
    internal fun withoutSuggestions(json: String): String {
        val out = StringBuilder()
        var from = 0
        while (true) {
            val m = suggestionsKey.find(json, from) ?: break
            out.append(json, from, m.range.first)
            from = skipValue(json, m.range.last + 1)
        }
        out.append(json, from, json.length)
        return out.toString()
    }

    /** Index just past the JSON value starting at [start] (array, object or scalar). */
    private fun skipValue(s: String, start: Int): Int {
        var i = start
        var depth = 0
        var inString = false
        while (i < s.length) {
            val c = s[i]
            when {
                inString -> if (c == '\\') i++ else if (c == '"') { inString = false; if (depth == 0) return i + 1 }
                c == '"' -> inString = true
                c == '[' || c == '{' -> depth++
                c == ']' || c == '}' -> { if (depth == 0) return i; depth--; if (depth == 0) return i + 1 }
                c == ',' && depth == 0 -> return i
            }
            i++
        }
        return s.length
    }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '\\' || i + 1 >= s.length) { out.append(c); i++; continue }
            when (val n = s[i + 1]) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> Unit
                'u' -> {
                    val code = if (i + 6 <= s.length) s.substring(i + 2, i + 6).toIntOrNull(16) else null
                    // Surrogate pairs (emoji) come as two escapes and join up in the builder.
                    if (code != null) { out.append(code.toChar()); i += 4 } else out.append("\\u")
                }
                else -> out.append(n)
            }
            i += 2
        }
        return out.toString()
    }
}

/** What to show in the inbox for a message with no text, from its attachments' types. */
object AttachmentLabel {
    fun of(contentTypes: List<String>): String {
        val types = contentTypes.map { it.trim().lowercase() }
        return when {
            types.isEmpty() -> ""
            // A video usually comes with a still image; the video is what was sent.
            types.any { it.startsWith("video/") } -> "🎥 Video"
            types.any { it.startsWith("image/") } -> "📷 Photo"
            types.any { it.startsWith("audio/") } -> "🎵 Audio"
            types.any { "vcard" in it } -> "👤 Contact"
            else -> "📎 Attachment"
        }
    }
}

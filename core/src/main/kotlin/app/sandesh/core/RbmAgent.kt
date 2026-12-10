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
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"
    private val base32 = Regex("""^[a-z2-7]{16,}$""")
    // An agent id: lowercase words joined by "_", ending in "_agent", maybe with the RBM domain.
    // Nothing else counts, so a sender that merely decodes to text isn't trusted as a brand.
    private val agentId = Regex("""^[a-z0-9][a-z0-9_.\-]*_agent(@rbm\.goog)?$""")

    /** Names that don't read right with only a capital first letter. */
    private val words = mapOf(
        "bigbasket" to "BigBasket", "phonepe" to "PhonePe", "paytm" to "Paytm", "ajio" to "AJIO",
        "hdfc" to "HDFC", "icici" to "ICICI", "sbi" to "SBI", "idfc" to "IDFC", "hsbc" to "HSBC",
        "pnb" to "PNB", "lic" to "LIC", "irctc" to "IRCTC", "upi" to "UPI", "emi" to "EMI", "kfc" to "KFC",
        "jiomart" to "JioMart", "makemytrip" to "MakeMyTrip", "bookmyshow" to "BookMyShow",
        "tatacliq" to "Tata CLiQ", "1mg" to "1mg", "dmart" to "DMart", "olx" to "OLX", "bsnl" to "BSNL",
    )

    /** The agent id hidden in [address], or null when it isn't an RCS business sender. */
    fun agentId(address: String): String? {
        val raw = address.trim().lowercase()
        if (raw.endsWith("@rbm.goog") && agentId.matches(raw)) return raw
        val local = raw.substringBefore('@')
        if (!base32.matches(local)) return null
        val decoded = decode(local) ?: return null
        return decoded.takeIf { agentId.matches(it) }
    }

    /** "bigbasket_xjb58qp_agent@rbm.goog" → "BigBasket"; null when [address] isn't an agent. */
    fun name(address: String): String? = agentId(address)?.let(::nameOf)

    internal fun nameOf(id: String): String {
        var parts = id.substringBefore('@').split('_', '-', '.').filter { it.isNotEmpty() }
        // Agent ids end in "_<random letters>_agent": neither is part of the brand's name.
        if (parts.size > 1 && parts.last() == "agent") parts = parts.dropLast(1)
        if (parts.size > 1) parts = parts.dropLast(1)
        return parts.joinToString(" ") { w -> words[w] ?: w.replaceFirstChar { it.uppercaseChar() } }
    }

    /** Lowercase RFC 4648 base32 without padding; null unless it decodes to plain text. */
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
 * chat may be stored with. Reads only string values of those keys, so it needs no JSON library.
 */
object RichCardText {
    private val field = Regex(""""(title|description|text)"\s*:\s*"((?:[^"\\]|\\.)*)"""")

    fun extract(json: String): String =
        field.findAll(json).map { unescape(it.groupValues[2]).trim() }
            .filter { it.isNotEmpty() }.distinct().joinToString("\n")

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
                'u' -> if (i + 5 < s.length) {
                    s.substring(i + 2, i + 6).toIntOrNull(16)?.let { out.append(it.toChar()) }
                    i += 4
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
        val types = contentTypes.map { it.lowercase() }
        return when {
            types.isEmpty() -> ""
            types.any { it.startsWith("image/") } -> "📷 Photo"
            types.any { it.startsWith("video/") } -> "🎥 Video"
            types.any { it.startsWith("audio/") } -> "🎵 Audio"
            types.any { "vcard" in it } -> "👤 Contact"
            else -> "📎 Attachment"
        }
    }
}

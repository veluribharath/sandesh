package app.sandesh.core

/**
 * Reads an "sms:" / "smsto:" link from another app, such as
 *   sms:+919811111111,98222%2022222?body=See%20you%20at%205
 * Give it the part after the scheme, still percent-encoded.
 */
data class SmsLink(val recipients: List<String>, val body: String?) {
    companion object {
        fun parse(encoded: String?): SmsLink {
            if (encoded.isNullOrBlank()) return SmsLink(emptyList(), null)
            val people = encoded.substringBefore('?')
            val query = encoded.substringAfter('?', "")
            val recipients = people.split(',', ';')
                .map { decode(it).trim() }
                .filter { it.isNotEmpty() }
            val body = query.split('&')
                .firstOrNull { it.substringBefore('=').equals("body", ignoreCase = true) }
                ?.substringAfter('=', "")
                ?.let(::decode)
            return SmsLink(recipients, body)
        }

        /** Percent-decoding only: unlike form decoding, "+" stays a plus (as in "+91"). */
        private fun decode(s: String): String {
            if ('%' !in s) return s
            val out = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                val hex = if (c == '%' && i + 2 < s.length) s.substring(i + 1, i + 3).takeIf { h -> h.all { it.isLetterOrDigit() } }?.toIntOrNull(16) else null
                if (hex != null) { out.write(hex); i += 3 }
                else { out.write(c.toString().toByteArray(Charsets.UTF_8)); i++ }
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }
}

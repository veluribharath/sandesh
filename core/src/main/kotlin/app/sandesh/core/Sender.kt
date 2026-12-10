package app.sandesh.core

/**
 * What we can tell about who sent an SMS, just from the sender field.
 *
 * In India, businesses must send SMS through registered DLT "headers" such as
 * `AX-HDFCBK-S`:
 *   - `AX`      two letters for the telecom operator and circle (ignored)
 *   - `HDFCBK`  the registered sender name (the "entity")
 *   - `S`       TRAI message-type suffix: P = promotional, S = service,
 *               T = transactional, G = government
 * Older headers have no suffix (`VM-HDFCBK`), and real people show up as phone numbers.
 */
sealed interface Sender {
    /** A phone number, so very likely a real person. */
    data class Person(val number: String) : Sender

    /** A DLT business header. [type] is null when the header has no suffix. */
    data class Business(val entity: String, val type: MessageType?) : Sender

    /**
     * An RCS business chat (BigBasket, AJIO…), with its readable [name]. See [RbmAgent].
     * [verified] when the id carries Google's RBM domain.
     */
    data class Agent(val id: String, val name: String) : Sender {
        val verified: Boolean get() = RbmAgent.isVerified(id)
    }

    /** Anything else (short codes, odd formats). */
    data class Unknown(val raw: String) : Sender
}

/**
 * The business behind a sender, for matching banks, wallets and shops: the DLT entity
 * ("HDFCBK"), or an RCS brand's name ("HDFC Bank Loan"). Null for people and unknown senders.
 */
val Sender.entity: String?
    get() = when (this) {
        is Sender.Business -> entity
        is Sender.Agent -> name
        else -> null
    }

enum class MessageType { PROMOTIONAL, SERVICE, TRANSACTIONAL, GOVERNMENT }

object SenderParser {
    private val dltHeader = Regex("""^[A-Z]{2}-([A-Z0-9]{3,9})(?:-([PSTG]))?$""")
    // Some phones strip the operator prefix and show only "HDFCBK", "GPAY", "UIDAI", "SBIN", etc.
    private val bareEntity = Regex("""^[A-Z][A-Z0-9]{3,8}$""")
    // Also "+1 (555) 123-4567", "98765.43210" and non-breaking spaces. Same rule as the iPhone app.
    private val phone = Regex("""^\+?\(?[0-9][0-9 \-(). ]{7,20}$""")

    fun parse(address: String): Sender {
        val raw = address.trim()
        val upper = raw.uppercase()

        dltHeader.matchEntire(upper)?.let { m ->
            val type = when (m.groupValues[2]) {
                "P" -> MessageType.PROMOTIONAL
                "S" -> MessageType.SERVICE
                "T" -> MessageType.TRANSACTIONAL
                "G" -> MessageType.GOVERNMENT
                else -> null
            }
            return Sender.Business(m.groupValues[1], type)
        }
        if (phone.matches(raw)) {
            val digits = raw.filter { it.isDigit() }
            // 5–6 digit short codes are businesses, not people.
            return if (digits.length in 10..15) Sender.Person(raw) else Sender.Unknown(raw)
        }
        // Some phones strip the operator prefix and show only "HDFCBK".
        if (bareEntity.matches(upper)) return Sender.Business(upper, null)
        RbmAgent.agentId(raw)?.let { return Sender.Agent(it, RbmAgent.nameOf(it)) }
        return Sender.Unknown(raw)
    }
}

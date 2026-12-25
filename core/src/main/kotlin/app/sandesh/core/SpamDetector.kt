package app.sandesh.core

/** Why a message looks like a scam, in words an older reader understands. */
data class SpamVerdict(val reason: String)

/**
 * Spots the common Indian SMS scams with plain text rules on the phone: fake KYC / account-block
 * warnings, electricity-cut threats, prize and lottery wins, easy-money job offers and instant
 * loan apps. Each needs a hook (a link or a phone number to call) to count.
 *
 * Registered business headers (AX-HDFCBK-S) are trusted much more than phone numbers, because
 * real banks also say "update your KYC". From those, only dangerous links or prize claims count.
 * Government (-G) headers and real OTPs are never flagged. Nothing is ever deleted: flagged
 * messages only move to the Spam folder, where the user can put them back.
 */
object SpamDetector {
    private val opt = RegexOption.IGNORE_CASE
    private val multiOpts = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    private val link = Regex("""(https?://|www\.)\S+|(?<![@\d.])\b[a-z][a-z0-9-]{1,}\.(?:com|in|net|org|xyz|top|click|link|info|live|online|site|club|buzz|icu|cfd|sbs|shop|vip|me|ly|gy|co|cc|io)(?:/\S*)?\b""", opt)
    private val shortener = Regex("""\b(bit\.ly|tinyurl\.com|cutt\.ly|rb\.gy|t\.ly|is\.gd|shorturl\.at|tiny\.cc|ow\.ly|goo\.gl|rebrand\.ly|s\.id|v\.gd|u\.to|t\.co)\b""", opt)
    private val riskyLink = Regex(
        """https?://\d{1,3}(?:\.\d{1,3}){3}|\.apk\b|\b[a-z0-9-]+\.(?:xyz|top|click|buzz|icu|cfd|sbs|vip|rest|monster|cyou|lat|quest|bond|loan|work)\b""", opt,
    )
    private val chatLink = Regex("""\b(wa\.me|chat\.whatsapp\.com|t\.me|telegram\.me)\b""", opt)
    private val phoneToCall = Regex("""(?:call|contact|whatsapp|ring|dial)\D{0,25}(?:\+?91[\s-]?)?[6-9]\d{4}[\s-]?\d{5}\b""", opt)

    private val kycThreat = Regex(
        """\b(?:kyc|pan(?:\s*card)?|aadhaa?r)\b.{0,50}\b(?:updat|expir|block|suspend|deactivat|verif|link|pending|incomplete)|\b(?:account|a/c|acct|card|sim|wallet|netbanking|yono)\b.{0,40}\b(?:will be|has been|is|are|got)\s+(?:temporarily\s+)?(?:blocked|suspended|deactivated|closed|frozen|on hold|locked)""",
        multiOpts,
    )
    private val powerThreat = Regex("""\b(?:electricity|power|bijli)\b.{0,80}\b(?:disconnect|cut|discontinu)""", multiOpts)
    private val prize = Regex(
        """\b(?:you(?:'ve| have)? won|won (?:rs|inr|₹)|winner|lottery|lucky draw|kbc|jackpot|prize money|claim (?:your|now|the)|selected for (?:a )?(?:cash )?reward|gift card worth|reward points? (?:expir|worth))""",
        opt,
    )
    private val jobOffer = Regex(
        """\b(?:part[- ]?time|work from home|home based|daily income|earn)\b.{0,60}(?:rs\.?|₹|inr|per day|daily|/day|\d{4,})|\b(?:like (?:youtube )?videos|task based|telegram task|rate hotels)\b""",
        multiOpts,
    )
    private val loanBait = Regex("""\b(?:instant loan|loan approved|pre-?approved loan|loan of (?:rs|₹|inr)).{0,60}\b(?:click|download|apply|link|app)""", multiOpts)
    private val urgent = Regex("""\b(?:immediately|urgent(?:ly)?|tonight|today itself|within (?:24|48) ?hrs?|last (?:warning|chance|reminder)|final notice)\b""", opt)

    /**
     * Registered business headers, and RCS brands on Google's own domain (Google verifies those).
     * An agent that only decodes to a brand-like name isn't registered.
     */
    fun isRegistered(address: String): Boolean =
        if (Region.isUs) UsSender.of(address) == UsSender.TRUSTED else isRegistered(SenderParser.parse(address))

    private fun isRegistered(sender: Sender) = sender is Sender.Business || (sender is Sender.Agent && sender.verified)

    fun check(address: String, body: String): SpamVerdict? {
        if (Region.isUs) return UsSpamDetector.check(address, body)
        val sender = SenderParser.parse(address)
        if (sender is Sender.Business && sender.type == MessageType.GOVERNMENT) return null
        // A real code from a bank shouldn't vanish; scam texts rarely carry an OTP.
        val registered = isRegistered(sender)
        if (OtpExtractor.looksLikeOtp(body) && registered) return null

        val hasLink = link.containsMatchIn(body)
        val risky = riskyLink.containsMatchIn(body)
        val short = shortener.containsMatchIn(body)
        val hook = hasLink || phoneToCall.containsMatchIn(body) || chatLink.containsMatchIn(body)

        val reason = when {
            powerThreat.containsMatchIn(body) -> "Threatens to cut your electricity"
            kycThreat.containsMatchIn(body) -> "Warns your account or KYC will be blocked"
            prize.containsMatchIn(body) -> "Says you won a prize or reward"
            jobOffer.containsMatchIn(body) -> "Offers easy money for online work"
            loanBait.containsMatchIn(body) -> "Pushes an instant loan app"
            else -> null
        }

        if (registered) {
            // Registered senders: only a dangerous link, or a prize claim with a link.
            return when {
                risky -> SpamVerdict(reason?.let { "$it, with a suspicious link" } ?: "Has a suspicious link")
                reason != null && prize.containsMatchIn(body) && hasLink && (short || urgent.containsMatchIn(body)) -> SpamVerdict(reason)
                else -> null
            }
        }
        // Phone numbers and unknown senders: a scam story plus a hook, or a plainly dangerous link.
        return when {
            reason != null && hook -> SpamVerdict(reason)
            risky -> SpamVerdict("Has a suspicious link")
            short && urgent.containsMatchIn(body) -> SpamVerdict("Urgent message with a hidden link")
            else -> null
        }
    }
}

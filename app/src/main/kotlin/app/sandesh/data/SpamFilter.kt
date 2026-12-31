package app.sandesh.data

import android.content.Context
import android.content.SharedPreferences
import android.provider.Telephony
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.sandesh.core.BlockedBusiness
import app.sandesh.core.Classifier
import app.sandesh.core.Sender
import app.sandesh.core.SenderKey
import app.sandesh.core.SenderParser
import app.sandesh.core.SpamDetector
import app.sandesh.core.SpamVerdict
import app.sandesh.settings.Prefs

/**
 * Decides which chats go to the Spam folder. Nothing is deleted or changed in the SMS database:
 * a spam chat is only hidden from the tabs and stays silent. The user's own word wins both ways:
 * "Not spam" keeps a sender out for good, "Move to spam" puts one in, even a saved contact. Automatic
 * detection is behind Settings > Try new features; the user's own "Move to spam" always works.
 */
class SpamFilter private constructor(private val context: Context, private val sp: SharedPreferences) {
    @Volatile private var notSpam: Set<String> = sp.getStringSet(NOT_SPAM, emptySet()).orEmpty().toSet()
    @Volatile private var reported: Set<String> = sp.getStringSet(REPORTED, emptySet()).orEmpty().toSet()
    /** Businesses the user blocked, as [SenderKey]s, so a block covers every sender ID they use. */
    private var blocked: Set<String> by androidx.compose.runtime.mutableStateOf(sp.getStringSet(BLOCKED, emptySet()).orEmpty().toSet())
    @Volatile var revision: Int = 0
        private set

    /** When the Spam folder was last opened; the inbox banner only counts spam newer than this. */
    var seenAt by androidx.compose.runtime.mutableLongStateOf(sp.getLong(SEEN_AT, 0L))
        private set

    fun markSeen(now: Long = System.currentTimeMillis()) { seenAt = now; sp.edit().putLong(SEEN_AT, now).apply() }

    /**
     * [incoming] false (the newest message is the user's own) still honours a report, but skips detection.
     *
     * [earlier] gives the chat's other recent texts (see [RecentTexts]), asked for only when [body] itself
     * looks fine: a scammer's "Sir kindly do it fast" must not bring the whole chat back to the inbox.
     */
    fun verdict(
        address: String,
        body: String,
        incoming: Boolean = true,
        earlier: () -> List<String> = { emptyList() },
    ): SpamVerdict? {
        // Spam goes by sender. A group's address would match one member's number, so groups are
        // never spam, whatever was said about their members.
        if (isGroup(address)) return null
        val keys = keys(address)
        // A blocked business's codes and account alerts still show, and a chat holding a recent one
        // stays in the inbox: the advert after a debit alert must not take the alert away with it.
        // (The texts are newest first and start with this one.)
        if (isBlocked(address) && !BlockedBusiness.getsThrough(address, body) &&
            earlier().withIndex().none { (i, text) -> BlockedBusiness.keepsChat(address, text, textsSince = i) }
        ) return SpamVerdict(BLOCKED_REASON)
        if (keys.any { it in notSpam }) return null
        if (keys.any { it in reported }) return SpamVerdict(REPORTED_REASON)
        if (!Prefs.get(context).isOn(app.sandesh.settings.Feature.SPAM)) return null
        if (!incoming) return null
        if (!Prefs.get(context).hideSpam) return null
        if (Contacts.isSaved(context, address)) return null
        SpamDetector.check(address, body)?.let { return it }
        // One bad text from a bank's or shop's registered header must not hide its real alerts, nor one
        // from a short code (many businesses share those), and a code never goes missing.
        if (SpamDetector.isRegistered(address) || isShortCode(address) || Classifier.looksLikeOtp(address, body)) return null
        return earlier().firstNotNullOfOrNull { SpamDetector.check(address, it) }
    }

    /** Back to the inbox, and never flagged again. Returns what was there before, for Undo. */
    fun markNotSpam(addresses: Collection<String>): Map<String, Mark> = set(addresses, Mark.NOT_SPAM)

    /** Into Spam, with all the sender's future texts. Returns what was there before, for Undo. */
    fun report(addresses: Collection<String>): Map<String, Mark> = set(addresses, Mark.SPAM)

    /**
     * Blocks a business under all its sender IDs. Its texts go silently to Spam, so one that
     * was misjudged can still be found; see [BlockedBusiness] for what gets through.
     */
    fun block(address: String): Map<String, Mark> = if (isBusiness(address)) set(listOf(address), Mark.BLOCKED) else emptyMap()

    fun unblock(address: String): Map<String, Mark> = synchronized(this) {
        if (isBlocked(address)) set(listOf(address), Mark.NONE) else emptyMap()
    }

    /** Never a group: its members' sender IDs may all be one business's. */
    fun isBlocked(address: String): Boolean = !isGroup(address) && SenderKey.of(address) in blocked

    /** The sender names (HDFCBK) of the blocked businesses. */
    val blockedBusinesses: List<String> get() = blocked.map { it.removePrefix("biz:") }.sorted()

    /** A text that must not make a sound, whichever folder its chat is in. */
    fun silences(address: String, body: String): Boolean = isBlocked(address) && !BlockedBusiness.getsThrough(address, body)

    /** Puts back what [report], [markNotSpam] or [block] returned. */
    fun restore(before: Map<String, Mark>) = synchronized(this) {
        before.forEach { (address, mark) -> put(address, mark) }
        save()
    }

    enum class Mark { NONE, SPAM, NOT_SPAM, BLOCKED }

    private fun set(addresses: Collection<String>, mark: Mark): Map<String, Mark> = synchronized(this) {
        val before = LinkedHashMap<String, Mark>()
        addresses.filterNot(::isGroup).forEach { a ->
            if (before.keys.any { SenderKey.of(it) == SenderKey.of(a) }) return@forEach
            val keys = keys(a)
            before[a] = when {
                keys.any { it in blocked } -> Mark.BLOCKED
                keys.any { it in reported } -> Mark.SPAM
                keys.any { it in notSpam } -> Mark.NOT_SPAM
                else -> Mark.NONE
            }
            put(a, mark)
        }
        save()
        before
    }

    /** Clears every key this sender may be saved under, then saves [mark] under its [SenderKey]. */
    private fun put(address: String, mark: Mark) {
        val keys = keys(address)
        val key = SenderKey.of(address)
        // Added to its new set first: a text arriving meanwhile must not find the sender in none.
        when (mark) {
            Mark.SPAM -> reported = reported - keys + key
            Mark.NOT_SPAM -> notSpam = notSpam - keys + key
            Mark.BLOCKED -> blocked = blocked - keys + key
            Mark.NONE -> Unit
        }
        if (mark != Mark.NOT_SPAM) notSpam = notSpam - keys
        if (mark != Mark.SPAM) reported = reported - keys
        if (mark != Mark.BLOCKED) blocked = blocked - keys
    }

    private fun save() {
        revision++ // the local index re-sorts chats when this changes
        sp.edit().putStringSet(NOT_SPAM, notSpam).putStringSet(REPORTED, reported).putStringSet(BLOCKED, blocked).apply()
    }

    companion object {
        const val REPORTED_REASON = "You moved this sender to Spam"
        const val BLOCKED_REASON = "You blocked this business"
        private const val NOT_SPAM = "not_spam"
        private const val REPORTED = "reported"
        private const val BLOCKED = "blocked"
        private const val SEEN_AT = "seen_at"
        @Volatile private var instance: SpamFilter? = null

        internal fun resetForTests() { instance = null }

        fun get(context: Context): SpamFilter = instance ?: synchronized(this) {
            instance ?: SpamFilter(context.applicationContext, context.applicationContext.getSharedPreferences("spam", Context.MODE_PRIVATE)).also { instance = it }
        }

        private fun isShortCode(address: String) = address.none { it.isLetter() } && address.count { it.isDigit() } < 10

        /** An address for a name from [blockedBusinesses]; short names (VFS) don't read as one on their own. */
        fun addressOf(business: String) = "XX-$business"

        /** A registered sender name (AX-HDFCBK-S), not a phone number or short code. */
        fun isBusiness(address: String) = SenderParser.parse(address) is Sender.Business

        fun isGroup(address: String) = address.contains(',')

        /**
         * Where a sender may be saved: its [SenderKey] (so AX-BFLFIN-P and VM-BFLFIN-T, or an RBM
         * agent's two spellings, are one sender), and the older [normalize] key from v0.7.0.
         */
        fun keys(address: String): Set<String> = setOf(SenderKey.of(address), normalize(address))

        /** v0.7.0's key: "+91 98111-11111" and "9811111111" are the same sender. */
        fun normalize(address: String): String {
            // An RCS brand is the same sender whether its id is written out or in base32.
            app.sandesh.core.RbmAgent.agentId(address)?.let { return "RBM:" + it.substringBefore('@').uppercase() }
            val digits = address.filter { it.isDigit() }
            return if (digits.length >= 10 && address.none { it.isLetter() }) digits.takeLast(10) else address.trim().uppercase()
        }
    }
}

/**
 * Which of a chat's texts can keep it in Spam: those received in the last [WINDOW_MS] and since the
 * user last wrote back. Replying shows the user trusts the sender, and a wrong guess wears off.
 */
object RecentTexts {
    const val WINDOW_MS = 30L * 24 * 60 * 60 * 1000
    const val LIMIT = 50

    /** [newestFirst] pairs each message's type (Telephony.Sms.TYPE) with its text. */
    fun sinceLastReply(newestFirst: List<Pair<Int, String>>): List<String> =
        newestFirst.filter { it.first != Telephony.Sms.MESSAGE_TYPE_DRAFT }
            .takeWhile { it.first == Telephony.Sms.MESSAGE_TYPE_INBOX }
            .map { it.second }
}

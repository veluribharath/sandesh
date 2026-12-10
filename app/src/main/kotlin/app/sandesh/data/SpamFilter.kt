package app.sandesh.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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

    /** [incoming] false (the newest message is the user's own) still honours a report, but skips detection. */
    /** When the Spam folder was last opened; the inbox banner only counts spam newer than this. */
    var seenAt by androidx.compose.runtime.mutableLongStateOf(sp.getLong(SEEN_AT, 0L))
        private set

    fun markSeen(now: Long = System.currentTimeMillis()) { seenAt = now; sp.edit().putLong(SEEN_AT, now).apply() }

    fun verdict(address: String, body: String, incoming: Boolean = true): SpamVerdict? {
        val key = normalize(address)
        if (key in notSpam) return null
        if (key in reported) return SpamVerdict(REPORTED_REASON)
        if (!Prefs.get(context).isOn(app.sandesh.settings.Feature.SPAM)) return null
        if (!incoming) return null
        if (!Prefs.get(context).hideSpam) return null
        if (address.contains(',')) return null // group chats
        if (Contacts.isSaved(context, address)) return null
        return SpamDetector.check(address, body)
    }

    /** Back to the inbox, and never flagged again. */
    fun markNotSpam(addresses: Collection<String>) = update { n, r -> (n + addresses.map(::normalize)) to (r - addresses.map(::normalize).toSet()) }

    fun report(addresses: Collection<String>) = update { n, r -> (n - addresses.map(::normalize).toSet()) to (r + addresses.map(::normalize)) }

    /** What the user had said about each of these senders, so a move can be undone. */
    fun marks(addresses: Collection<String>): Map<String, Mark> = addresses.associate { a ->
        val key = normalize(a)
        key to when (key) { in reported -> Mark.SPAM; in notSpam -> Mark.NOT_SPAM; else -> Mark.NONE }
    }

    /** Puts back what [marks] returned. */
    fun restore(before: Map<String, Mark>) = update { n, r ->
        (n - before.keys + before.filterValues { it == Mark.NOT_SPAM }.keys) to (r - before.keys + before.filterValues { it == Mark.SPAM }.keys)
    }

    enum class Mark { NONE, SPAM, NOT_SPAM }

    private fun update(change: (Set<String>, Set<String>) -> Pair<Set<String>, Set<String>>) = synchronized(this) {
        val (n, r) = change(notSpam, reported)
        notSpam = n; reported = r
        sp.edit().putStringSet(NOT_SPAM, n).putStringSet(REPORTED, r).apply()
    }

    companion object {
        const val REPORTED_REASON = "You moved this sender to Spam"
        private const val NOT_SPAM = "not_spam"
        private const val REPORTED = "reported"
        private const val SEEN_AT = "seen_at"
        @Volatile private var instance: SpamFilter? = null

        fun get(context: Context): SpamFilter = instance ?: synchronized(this) {
            instance ?: SpamFilter(context.applicationContext, context.applicationContext.getSharedPreferences("spam", Context.MODE_PRIVATE)).also { instance = it }
        }

        /** "+91 98111-11111" and "9811111111" are the same sender. */
        fun normalize(address: String): String {
            val digits = address.filter { it.isDigit() }
            return if (digits.length >= 10 && address.none { it.isLetter() }) digits.takeLast(10) else address.trim().uppercase()
        }
    }
}

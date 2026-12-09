package app.sandesh.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.sandesh.core.SenderKey
import app.sandesh.core.SpamDetector
import app.sandesh.core.SpamVerdict
import app.sandesh.settings.Prefs

/**
 * Decides which chats go to the Spam folder. Nothing is deleted or changed in the SMS database:
 * a spam chat is only hidden from the tabs and stays silent. The user's own word wins both ways:
 * "Not spam" keeps a sender out for good, "Report spam" puts one in. Saved contacts are never spam.
 */
class SpamFilter private constructor(private val context: Context, private val sp: SharedPreferences) {
    @Volatile private var notSpam: Set<String> = sp.getStringSet(NOT_SPAM, emptySet()).orEmpty().toSet()
    @Volatile private var reported: Set<String> = sp.getStringSet(REPORTED, emptySet()).orEmpty().toSet()
    @Volatile var revision: Int = 0
        private set

    /** When the Spam folder was last opened; the inbox banner only counts spam newer than this. */
    var seenAt by androidx.compose.runtime.mutableLongStateOf(sp.getLong(SEEN_AT, 0L))
        private set

    fun markSeen(now: Long = System.currentTimeMillis()) { seenAt = now; sp.edit().putLong(SEEN_AT, now).apply() }

    /** [incoming] false (the newest message is the user's own) still honours a report, but skips detection. */
    fun verdict(address: String, body: String, incoming: Boolean = true): SpamVerdict? {
        if (!Prefs.get(context).isOn(app.sandesh.settings.Feature.SPAM)) return null
        val key = normalize(address)
        val legacy = legacyNormalize(address)
        if (key in notSpam || legacy in notSpam) return null
        if (key in reported || legacy in reported) return SpamVerdict("You reported this sender as spam")
        if (!incoming) return null
        if (!Prefs.get(context).hideSpam) return null
        if (address.contains(',')) return null // group chats
        if (Contacts.isSaved(context, address)) return null
        return SpamDetector.check(address, body)
    }

    /** Back to the inbox, and never flagged again. */
    fun markNotSpam(addresses: Collection<String>) = update { n, r ->
        val keys = addresses.map(::normalize).toSet()
        val legacy = addresses.map(::legacyNormalize).toSet()
        (n + keys) to (r - keys - legacy)
    }

    fun report(addresses: Collection<String>) = update { n, r ->
        val keys = addresses.map(::normalize).toSet()
        val legacy = addresses.map(::legacyNormalize).toSet()
        (n - keys - legacy) to (r + keys)
    }

    private fun update(change: (Set<String>, Set<String>) -> Pair<Set<String>, Set<String>>) = synchronized(this) {
        val (n, r) = change(notSpam, reported)
        notSpam = n; reported = r
        revision++
        sp.edit().putStringSet(NOT_SPAM, n).putStringSet(REPORTED, r).apply()
    }

    companion object {
        private const val NOT_SPAM = "not_spam"
        private const val REPORTED = "reported"
        private const val SEEN_AT = "seen_at"
        @Volatile private var instance: SpamFilter? = null

        fun get(context: Context): SpamFilter = instance ?: synchronized(this) {
            instance ?: SpamFilter(context.applicationContext, context.applicationContext.getSharedPreferences("spam", Context.MODE_PRIVATE)).also { instance = it }
        }

        /** Uses [SenderKey] so DLT prefixes ("AX-SCAMMR-P" and "VM-SCAMMR-P") and phone formats match consistently. */
        fun normalize(address: String): String = SenderKey.of(address)

        private fun legacyNormalize(address: String): String {
            val digits = address.filter { it.isDigit() }
            return if (digits.length >= 10 && address.none { it.isLetter() }) digits.takeLast(10) else address.trim().uppercase()
        }
    }
}

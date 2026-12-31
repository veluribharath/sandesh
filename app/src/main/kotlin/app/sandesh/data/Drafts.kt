package app.sandesh.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Half-written messages, one per chat, so leaving a chat (or Android closing the app) never loses
 * one. Kept in Sandesh's own storage on this phone, saved as the user types.
 *
 * Kept by who the chat is with, not by its thread id: Android can give a deleted chat's id to
 * someone else, and a draft must never turn up in another person's chat.
 */
class Drafts private constructor(private val sp: SharedPreferences) {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var all: Map<String, String> = sp.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()
    /** The same, for the screens to watch; changed only on the main thread, as in [Starred]. */
    private var shown by mutableStateOf(all)

    /** What was being written to [address] (several joined by ", " for a group), or null. */
    fun of(address: String): String? {
        val drafts = if (onMain()) shown else all
        return if (drafts.isEmpty()) null else drafts[key(address)]
    }

    private fun onMain() = Looper.myLooper() == Looper.getMainLooper()

    /** Remembers [text] for this chat; blank forgets it. */
    @Synchronized
    fun save(address: String, text: String) {
        val key = key(address)
        if (key.isEmpty()) return
        if (text.isBlank()) {
            if (key !in all) return
            all = all - key
            sp.edit().remove(key).apply()
        } else {
            all = all + (key to text)
            sp.edit().putString(key, text).apply()
        }
        if (onMain()) shown = all else mainHandler.post { shown = all }
    }

    /** [text] was sent. Text that came from a link in another app leaves the user's own draft alone. */
    @Synchronized
    fun sent(address: String, text: String) {
        if (all[key(address)]?.trim() == text.trim()) save(address, "")
    }

    companion object {
        @Volatile private var instance: Drafts? = null

        internal fun resetForTests() { instance = null }

        fun get(context: Context): Drafts = instance ?: synchronized(this) {
            instance ?: Drafts(context.applicationContext.getSharedPreferences("drafts", Context.MODE_PRIVATE)).also { instance = it }
        }

        /** "+91 98111-11111" and "9811111111" are one person, and a group is the same in any order. */
        private fun key(address: String): String =
            splitRecipients(address).map(SpamFilter::normalize).distinct().sorted().joinToString(",")
    }
}

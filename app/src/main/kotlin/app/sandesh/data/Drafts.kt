package app.sandesh.data

import android.content.Context
import android.content.SharedPreferences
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
    private var all by mutableStateOf(sp.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap())

    /** What was being written to [address] (several joined by ", " for a group), or null. */
    fun of(address: String): String? = if (all.isEmpty()) null else all[key(address)]

    /** Remembers [text] for this chat; blank forgets it. */
    @Synchronized
    fun save(address: String, text: String) {
        val key = key(address)
        if (text.isBlank()) {
            if (key !in all) return
            all = all - key
            sp.edit().remove(key).apply()
        } else {
            all = all + (key to text)
            sp.edit().putString(key, text).apply()
        }
    }

    /** [text] was sent. Text that came from a link in another app leaves the user's own draft alone. */
    fun sent(address: String, text: String) {
        if (of(address)?.trim() == text.trim()) save(address, "")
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

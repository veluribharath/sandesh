package app.sandesh.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Messages the user starred to find again quickly. Android's SMS database has no star column,
 * so the stars live in Sandesh's own storage on this phone, keyed by message id and time (so a
 * reused id after a delete never inherits an old star). Compose state, so screens redraw.
 */
class Starred private constructor(private val sp: SharedPreferences?) {
    var keys by mutableStateOf(sp?.getStringSet(KEY, emptySet()).orEmpty().toSet())
        private set

    fun isStarred(m: Message) = m.starKey in keys

    /** Stars them all, or, if every one is starred already, takes the stars off. */
    fun toggle(messages: Collection<Message>) {
        val ks = messages.map { it.starKey }.toSet()
        keys = if (ks.all { it in keys }) keys - ks else keys + ks
        sp?.edit()?.putStringSet(KEY, keys)?.apply()
    }

    /** Stars these keys (used when Recently deleted puts a starred message back). */
    fun add(ks: Set<String>) {
        keys = keys + ks
        sp?.edit()?.putStringSet(KEY, keys)?.apply()
    }

    /** Drops stars whose messages were deleted. */
    fun retain(existing: Set<String>) {
        if (keys.all { it in existing }) return
        keys = keys intersect existing
        sp?.edit()?.putStringSet(KEY, keys)?.apply()
    }

    companion object {
        private const val KEY = "starred"
        @Volatile private var instance: Starred? = null

        fun get(context: Context): Starred = instance ?: synchronized(this) {
            instance ?: Starred(context.applicationContext.getSharedPreferences("starred", Context.MODE_PRIVATE)).also { instance = it }
        }

        fun inMemory(keys: Set<String> = emptySet()) = Starred(null).apply { this.keys = keys }
    }
}

/** "s123@1733300000000": SMS or MMS, its id, and when it arrived. */
val Message.starKey: String get() = "$key@$date"

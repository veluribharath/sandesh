package app.sandesh.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Messages the user starred to find again quickly. Android's SMS database has no star column,
 * so the stars live in Sandesh's own storage on this phone, keyed by message id and time (so a
 * reused id after a delete never inherits an old star). Thread-safe across Main and IO callers.
 */
class Starred private constructor(private val sp: SharedPreferences?) {
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var backing: Set<String> = sp?.getStringSet(KEY, emptySet()).orEmpty().toSet()

    var keys by mutableStateOf(backing)
        private set

    fun isStarred(m: Message) = m.starKey in backing

    /** Stars them all, or, if every one is starred already, takes the stars off. */
    fun toggle(messages: Collection<Message>) {
        val ks = messages.map { it.starKey }.toSet()
        update { cur -> if (ks.all { it in cur }) cur - ks else cur + ks }
    }

    /** Stars these keys (used when Recently deleted puts a starred message back). */
    fun add(ks: Set<String>) {
        if (ks.isEmpty()) return
        update { cur -> cur + ks }
    }

    /** Drops stars whose messages were deleted. */
    fun retain(existing: Set<String>) {
        update { cur -> if (cur.all { it in existing }) cur else cur intersect existing }
    }

    private fun update(transform: (Set<String>) -> Set<String>) {
        val next = synchronized(lock) {
            val updated = transform(backing)
            if (updated == backing) return
            backing = updated
            sp?.edit()?.putStringSet(KEY, updated)?.apply()
            updated
        }
        if (Looper.myLooper() == Looper.getMainLooper()) keys = next
        else mainHandler.post { keys = backing }
    }

    companion object {
        private const val KEY = "starred"
        @Volatile private var instance: Starred? = null

        internal fun resetForTests() { instance = null }

        fun get(context: Context): Starred = instance ?: synchronized(this) {
            instance ?: Starred(context.applicationContext.getSharedPreferences("starred", Context.MODE_PRIVATE)).also { instance = it }
        }

        fun inMemory(keys: Set<String> = emptySet()) = Starred(null).apply {
            this.backing = keys
            this.keys = keys
        }
    }
}

/** "s123@1733300000000": SMS or MMS, its id, and when it arrived. */
val Message.starKey: String get() = "$key@$date"

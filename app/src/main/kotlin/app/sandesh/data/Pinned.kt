package app.sandesh.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Chats the user pinned to the top of their tab. The SMS database has no pin column, so the
 * thread ids live in Sandesh's own storage on this phone. Thread-safe Compose state.
 */
class Pinned private constructor(private val sp: SharedPreferences?) {
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var backing: Set<Long> = sp?.getStringSet(KEY, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    var ids by mutableStateOf(backing)
        private set

    /** Pins them all, or, if every one is pinned already, unpins them. */
    fun toggle(threadIds: Collection<Long>) {
        val ts = threadIds.toSet()
        update { cur -> if (ts.all { it in cur }) cur - ts else cur + ts }
    }

    /** Forgets pins of chats that no longer exist, so a reused thread id never comes back pinned. */
    fun retain(existing: Set<Long>) {
        update { cur -> if (cur.all { it in existing }) cur else cur intersect existing }
    }

    private fun update(transform: (Set<Long>) -> Set<Long>) {
        val next = synchronized(lock) {
            val updated = transform(backing)
            if (updated == backing) return
            backing = updated
            sp?.edit()?.putStringSet(KEY, updated.map { it.toString() }.toSet())?.apply()
            updated
        }
        if (Looper.myLooper() == Looper.getMainLooper()) ids = next
        else mainHandler.post { ids = backing }
    }

    companion object {
        private const val KEY = "pinned"
        @Volatile private var instance: Pinned? = null

        internal fun resetForTests() { instance = null }

        fun get(context: Context): Pinned = instance ?: synchronized(this) {
            instance ?: Pinned(context.applicationContext.getSharedPreferences("pinned", Context.MODE_PRIVATE)).also { instance = it }
        }

        fun inMemory(ids: Set<Long> = emptySet()) = Pinned(null).apply {
            this.backing = ids
            this.ids = ids
        }
    }
}

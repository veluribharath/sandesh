package app.sandesh.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Chats the user pinned to the top of their tab. The SMS database has no pin column, so the
 * thread ids live in Sandesh's own storage on this phone. Compose state, so the inbox redraws.
 */
class Pinned private constructor(private val sp: SharedPreferences?) {
    var ids by mutableStateOf(sp?.getStringSet(KEY, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet())
        private set

    /** Pins them all, or, if every one is pinned already, unpins them. */
    fun toggle(threadIds: Collection<Long>) {
        val ts = threadIds.toSet()
        ids = if (ts.all { it in ids }) ids - ts else ids + ts
        save()
    }

    /** Forgets pins of chats that no longer exist, so a reused thread id never comes back pinned. */
    fun retain(existing: Set<Long>) {
        if (ids.all { it in existing }) return
        ids = ids intersect existing
        save()
    }

    private fun save() { sp?.edit()?.putStringSet(KEY, ids.map { it.toString() }.toSet())?.apply() }

    companion object {
        private const val KEY = "pinned"
        @Volatile private var instance: Pinned? = null

        fun get(context: Context): Pinned = instance ?: synchronized(this) {
            instance ?: Pinned(context.applicationContext.getSharedPreferences("pinned", Context.MODE_PRIVATE)).also { instance = it }
        }

        fun inMemory(ids: Set<Long> = emptySet()) = Pinned(null).apply { this.ids = ids }
    }
}

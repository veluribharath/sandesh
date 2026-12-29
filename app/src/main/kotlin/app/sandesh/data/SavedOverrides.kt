package app.sandesh.data

import android.content.Context
import android.content.SharedPreferences
import app.sandesh.core.Category
import app.sandesh.core.CategoryOverride
import app.sandesh.core.CategoryOverrides

/**
 * The tabs the user picked for senders ("Move to category"), saved on this phone only,
 * so they survive restarts and also decide where that sender's future messages and
 * notifications go. Synchronized so rapid move + undo never commit out of order.
 */
object SavedOverrides {
    @Volatile private var loaded: CategoryOverrides? = null
    private var sp: SharedPreferences? = null
    @Volatile var revision: Int = 0
        private set

    /** Forgets the loaded choices, so each test starts like a fresh install. */
    internal fun resetForTests() = synchronized(this) { loaded = null; sp = null }

    fun get(context: Context): CategoryOverrides = loaded ?: synchronized(this) {
        loaded ?: run {
            val prefs = context.applicationContext.getSharedPreferences("category_overrides", Context.MODE_PRIVATE)
            sp = prefs
            CategoryOverrides(
                prefs.all.mapNotNull { (k, v) -> CategoryOverride.decode(v as? String)?.let { k to it } }.toMap(),
            ).also { loaded = it }
        }
    }

    /** Moves the chats (address and current tab) to [to], or back to automatic. Returns the undo info. */
    fun move(context: Context, chats: Collection<Pair<String, Category>>, to: Category?): Map<String, CategoryOverride?> =
        synchronized(this) {
            val o = get(context)
            val before = o.move(chats, to)
            save(o, before.keys)
            revision++
            before
        }

    fun restore(context: Context, before: Map<String, CategoryOverride?>) = synchronized(this) {
        val o = get(context)
        o.restore(before)
        save(o, before.keys)
        revision++
    }

    private fun save(o: CategoryOverrides, keys: Collection<String>) {
        val edit = sp?.edit() ?: return
        keys.forEach { k -> o[k]?.let { edit.putString(k, it.encode()) } ?: edit.remove(k) }
        edit.commit() // before the inbox reloads, so a crash can't lose the choice
        FinanceCache.invalidate() // a sender moved in or out of Updates changes what Finance counts
    }
}

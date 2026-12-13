package app.sandesh.data

import android.content.Context
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

/**
 * Finance reads a month of transactions and a year of account messages, and parsing them takes a
 * moment on a phone full of SMS. The results are kept in memory until the SMS database or a
 * sender's tab changes ([invalidate]), so going back to Finance is instant. Nothing is written to disk.
 */
object FinanceCache {
    private const val YEAR_MS = 365L * 86_400_000L
    @Volatile private var version = 0L
    private val memo = ConcurrentHashMap<String, Pair<Long, Any>>()

    /** Called whenever messages or "Move to category" choices change. */
    fun invalidate() { version++; memo.clear() }

    @Volatile private var watching = false

    /** Forgets cached results and the watcher, so each test starts like a fresh install. */
    internal fun resetForTests() = synchronized(this) { memo.clear(); watching = false }

    /** One watcher for the app's lifetime: an SMS saved while no screen is open still clears the cache. */
    private fun watch(context: Context) {
        if (watching) return
        synchronized(this) {
            if (watching) return
            val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = invalidate()
            }
            val resolver = context.applicationContext.contentResolver
            resolver.registerContentObserver(android.provider.Telephony.MmsSms.CONTENT_URI, true, observer)
            resolver.registerContentObserver(android.provider.Telephony.Sms.CONTENT_URI, true, observer)
            watching = true
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> get(context: Context, key: String, compute: () -> T): T {
        watch(context)
        val v = version
        memo[key]?.let { (at, value) -> if (at == v) return value as T }
        return compute().also { if (version == v) memo[key] = v to it }
    }

    /** Midnight a year ago: the same for every call today, so it can be cached. */
    fun yearAgo(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis - YEAR_MS

    /** The first moment of the month [offset] months from this one, and of the month after it. */
    fun monthRange(offset: Int): Pair<Calendar, Calendar> {
        val start = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.MONTH, offset)
        }
        return start to (start.clone() as Calendar).apply { add(Calendar.MONTH, 1) }
    }

    /** What's already in memory, without reading anything; null if it needs reading. */
    @Suppress("UNCHECKED_CAST")
    private fun <T> peek(key: String): T? = memo[key]?.takeIf { it.first == version }?.second as T?

    fun peekTransactions(from: Long, to: Long): List<FinanceItem>? = peek("tx:$from:$to")
    fun peekAccounts(since: Long = yearAgo()): List<AccountSummary>? = peek("accounts:$since")

    fun transactions(context: Context, from: Long, to: Long): List<FinanceItem> =
        get(context, "tx:$from:$to") { MessageStore(context).transactions(from, to) }

    fun accounts(context: Context, since: Long = yearAgo()): List<AccountSummary> =
        get(context, "accounts:$since") { summarizeAccounts(MessageStore(context).accountEvents(since)) }

    fun accountMessages(context: Context, account: AccountSummary, since: Long = yearAgo()): List<AccountMessage> =
        get(context, "account:${account.key}:$since") { MessageStore(context).accountMessages(account, since) }

    /** Reads this month and the accounts in the background, so the Finance tab opens with them. */
    fun warmUp(context: Context) {
        runCatching {
            val (start, end) = monthRange(0)
            transactions(context, start.timeInMillis, end.timeInMillis)
            accounts(context)
        }
    }
}

package app.sandesh.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import app.sandesh.Edition
import app.sandesh.core.Sender
import app.sandesh.core.SenderNames
import app.sandesh.core.SenderParser
import app.sandesh.core.UsShortCodes
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Turns "+919876543210" into "Amma", and "AX-HDFCBK-S" into "HDFC Bank".
 *
 * Uses a single bulk IO query of [ContactsContract.CommonDataKinds.Phone] kept in memory and
 * refreshed automatically via a [ContentObserver], so Compose screens never block the main
 * thread with per-row ContentResolver IPC calls.
 */
object Contacts {
    /** Fixed names injected by screenshot tests (takes precedence over the phone's contacts). */
    private val preloaded = ConcurrentHashMap<String, String>()
    /** Normalized last-10-digits -> display name, populated by one bulk IO query. */
    @Volatile private var byDigits: Map<String, String> = emptyMap()
    /** Exact trimmed number -> display name (for shorter numbers < 10 digits). */
    @Volatile private var byExact: Map<String, String> = emptyMap()
    @Volatile private var bulkLoaded: Boolean = false
    private val loading = AtomicBoolean(false)
    private val observerRegistered = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "SandeshContacts").apply { isDaemon = true } }
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Increments whenever the bulk contact map refreshes, so Compose rows redraw automatically. */
    var version by mutableIntStateOf(0)
        private set

    fun warmUp(context: Context) {
        val app = context.applicationContext
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        registerObserver(app)
        if (!loading.compareAndSet(false, true)) return
        executor.execute {
            try {
                loadBulk(app)
            } finally {
                loading.set(false)
            }
        }
    }

    fun displayName(context: Context, address: String): String {
        // Read [version] so any composable calling this recomposes once bulk load finishes.
        @Suppress("UNUSED_VARIABLE")
        val v = version
        preloaded[address]?.let { return it }
        return when (val s = SenderParser.parse(address)) {
            is Sender.Business -> SenderNames.friendly(s.entity)
            is Sender.Person -> lookupFast(context, address) ?: readable(address)
            is Sender.Agent -> s.name
            is Sender.Unknown -> (if (Edition.isUs) UsShortCodes.nameOf(address) else null) ?: address
        }
    }

    /** "+12065550147" as "(206) 555-0147" in the US edition; other countries' numbers stay in full. */
    private fun readable(number: String): String =
        if (Edition.isUs) android.telephony.PhoneNumberUtils.formatNumber(number.replace(Regex("""^\+?1(?=\D*[2-9])"""), ""), "US") ?: number else number

    /** True when this number is saved in the phone's contacts (even if its display name equals the number). */
    fun isSaved(context: Context, address: String): Boolean {
        if (preloaded.containsKey(address)) return true
        if (SenderParser.parse(address) !is Sender.Person) return false
        return lookupFast(context, address) != null
    }

    fun clearCache() {
        preloaded.clear()
        byDigits = emptyMap()
        byExact = emptyMap()
        bulkLoaded = false
    }

    /** Triggers an async refresh of the phone's contact map without wiping the current display names. */
    fun refresh(context: Context) {
        bulkLoaded = false
        warmUp(context)
    }

    @Volatile private var hadPermission: Boolean? = null

    /**
     * Forgets cached names when Contacts access was granted or taken away (say, in Android's
     * Settings) since the names were looked up. Returns true when it did.
     */
    fun refreshIfPermissionChanged(context: Context): Boolean {
        val now = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val before = hadPermission
        hadPermission = now
        if (before == null || before == now) return false
        byDigits = emptyMap()
        byExact = emptyMap()
        bulkLoaded = false
        warmUp(context)
        return true
    }

    /** Fixed names, for screenshot tests that have no contacts database. */
    fun preload(names: Map<String, String>) {
        preloaded.putAll(names)
    }

    private fun lookupFast(context: Context, address: String): String? {
        if (bulkLoaded) return matchInMemory(address)
        // Never perform synchronous ContentResolver IPC on the Main thread: warm up asynchronously
        // and let [version] trigger a cheap recomposition as soon as the single bulk query finishes.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            warmUp(context)
            return matchInMemory(address)
        }
        // Background thread (e.g. SmsDeliverReceiver): load bulk synchronously once, or fall back to single lookup.
        loadBulkSyncIfPermitted(context.applicationContext)
        return if (bulkLoaded) matchInMemory(address) else lookupSingle(context, address)
    }

    private fun matchInMemory(address: String): String? {
        val trimmed = address.trim()
        byExact[trimmed]?.let { return it }
        val key = digitKey(trimmed)
        return if (key != null) byDigits[key] else null
    }

    private fun loadBulkSyncIfPermitted(app: Context) {
        if (bulkLoaded) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return
        registerObserver(app)
        synchronized(this) {
            if (!bulkLoaded) loadBulk(app)
        }
    }

    private fun loadBulk(app: Context) {
        val digitsMap = HashMap<String, String>()
        val exactMap = HashMap<String, String>()
        val ok = runCatching {
            app.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ),
                null,
                null,
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val number = c.getString(0)?.trim() ?: continue
                    val name = c.getString(1)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    exactMap.putIfAbsent(number, name)
                    digitKey(number)?.let { digitsMap.putIfAbsent(it, name) }
                }
            }
        }.isSuccess
        if (ok) {
            byDigits = digitsMap
            byExact = exactMap
            bulkLoaded = true
            mainHandler.post { version++ }
        }
    }

    private fun lookupSingle(context: Context, number: String): String? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            context.contentResolver.query(
                uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
    }

    private fun registerObserver(app: Context) {
        if (!observerRegistered.compareAndSet(false, true)) return
        runCatching {
            app.contentResolver.registerContentObserver(
                ContactsContract.Contacts.CONTENT_URI,
                true,
                object : ContentObserver(mainHandler) {
                    override fun onChange(selfChange: Boolean) = refresh(app)
                },
            )
        }.onFailure { observerRegistered.set(false) }
    }

    private fun digitKey(number: String): String? {
        val digits = number.filter { it.isDigit() }
        return if (digits.length >= 10) digits.takeLast(10) else null
    }
}

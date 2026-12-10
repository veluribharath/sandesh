package app.sandesh.ui

import android.app.Application
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.sandesh.data.Conversation
import app.sandesh.data.Message
import app.sandesh.data.MessageStore
import app.sandesh.data.splitRecipients
import app.sandesh.data.starKey
import app.sandesh.data.Starred
import app.sandesh.data.DeletedChat
import app.sandesh.data.RecentlyDeleted
import app.sandesh.data.InboxSnapshot
import app.sandesh.data.Contacts
import app.sandesh.data.FinanceCache
import app.sandesh.settings.Prefs
import app.sandesh.sms.MmsSender
import app.sandesh.sms.SmsSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Holds what the screens show and reloads it whenever the SMS database changes
 * (new message arrives, a send finishes, another app deletes something...).
 */
class InboxViewModel(app: Application) : AndroidViewModel(app) {
    private val store = MessageStore(app)

    private val _conversations = MutableStateFlow<List<Conversation>?>(null)
    val conversations: StateFlow<List<Conversation>?> = _conversations

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages

    /** Threads with a message matching the current search, or null when not searching. */
    private val _searchHits = MutableStateFlow<Set<Long>?>(null)
    val searchHits: StateFlow<Set<Long>?> = _searchHits
    private var searchJob: Job? = null

    /** Messages matching the current search, newest first. */
    private val _found = MutableStateFlow<List<Message>>(emptyList())
    val found: StateFlow<List<Message>> = _found

    private val _upcoming = MutableStateFlow<UpcomingData?>(null)
    val upcoming: StateFlow<UpcomingData?> = _upcoming

    private val stars = Starred.get(app)
    private val _starred = MutableStateFlow<List<Message>>(emptyList())
    val starred: StateFlow<List<Message>> = _starred

    private val prefs = Prefs.get(app)
    private val bin by lazy { RecentlyDeleted.get(app) }
    private val _deleted = MutableStateFlow<List<DeletedChat>>(emptyList())
    val deleted: StateFlow<List<DeletedChat>> = _deleted
    /** Batches the last delete put in Recently deleted, so the snackbar can undo it. */
    private var lastDelete: kotlinx.coroutines.Deferred<List<Long>>? = null

    @Volatile private var openThread: Long? = null
    private val snapshot = InboxSnapshot(app)

    /**
     * Reload requests. One SMS change makes Android ping both observers below, and opening the
     * app asks again on resume; a conflated channel turns any burst into one read now and at
     * most one more after it, instead of several full reads of the SMS database running at once.
     */
    private val reloads = Channel<Unit>(Channel.CONFLATED)

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = reload()
    }
    /** Names changed in the Contacts app: forget the cached ones and redraw. */
    private val contactsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { Contacts.clearCache(); reload() }
    }

    init {
        // The last inbox shown, drawn at once while the fresh one loads. A small private file.
        _conversations.value = snapshot.read()
        // Covers both SMS and MMS changes.
        app.contentResolver.registerContentObserver(Telephony.MmsSms.CONTENT_URI, true, observer)
        app.contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
        runCatching { app.contentResolver.registerContentObserver(android.provider.ContactsContract.Contacts.CONTENT_URI, true, contactsObserver) }
        viewModelScope.launch(Dispatchers.IO) {
            var first = true
            for (r in reloads) {
                load()
                if (first) {
                    first = false
                    // Once the inbox is up, quietly read this month's Finance so that tab opens ready.
                    viewModelScope.launch(Dispatchers.IO) { kotlinx.coroutines.delay(1_500); FinanceCache.warmUp(getApplication()) }
                }
            }
        }
        reload()
    }

    fun reload() {
        reloads.trySend(Unit)
    }

    @Volatile private var lastLoadAt = android.os.SystemClock.elapsedRealtime()

    /**
     * Coming back to the app. The observers already saw any change made while it was away, so this
     * only re-reads when the last read is a little old (the SMS role may have come and gone), and
     * never right after the read the app just started with.
     */
    fun refreshOnResume() {
        if (android.os.SystemClock.elapsedRealtime() - lastLoadAt > 2_000) reload()
    }

    private var spamSettings: Pair<Boolean, Boolean>? = null

    /** Turning scam filtering on or off re-sorts the inbox; the first call only records the settings. */
    fun spamSettingsChanged(hide: Boolean, on: Boolean) {
        val now = hide to on
        if (spamSettings != null && spamSettings != now) reload()
        spamSettings = now
    }

    private fun load() {
        try {
            val start = android.os.SystemClock.elapsedRealtime()
            lastLoadAt = start
            val list = store.conversations()
            _conversations.value = list
            android.util.Log.i(TAG, "inbox loaded: ${list.size} chats in ${android.os.SystemClock.elapsedRealtime() - start} ms")
            snapshot.write(list)
            loadStarred()
            if (_upcoming.value != null) readUpcoming()
            openThread?.let { _messages.value = store.messages(it) }
        } catch (e: SecurityException) {
            // Not the default SMS app (yet, or any more): nothing to show, and nothing kept.
            _conversations.value = emptyList()
            snapshot.clear()
        } catch (e: Exception) {
            // One bad read must not stop every later reload.
            android.util.Log.w(TAG, "inbox load failed", e)
        }
    }

    /** Searches every message body, not just each conversation's latest one. */
    fun search(query: String) {
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchHits.value = null
            _found.value = emptyList()
            return
        }
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(250) // wait until typing pauses
            val hits = try {
                store.searchMessages(query)
            } catch (e: SecurityException) {
                emptyList()
            }
            _found.value = hits
            _searchHits.value = hits.map { it.threadId }.toSet()
        }
    }

    /** Stars the messages, or takes the stars off if they all have one. */
    fun toggleStar(messages: Collection<Message>) {
        stars.toggle(messages)
        viewModelScope.launch(Dispatchers.IO) { loadStarred() }
    }

    /** Card bills, journeys and parcels for the Upcoming screen. */
    fun loadUpcoming() {
        viewModelScope.launch(Dispatchers.IO) { readUpcoming() }
    }

    private fun readUpcoming() {
        val today = java.time.LocalDate.now()
        val since = today.minusDays(60).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        _upcoming.value = runCatching { UpcomingData(store.bills(since), store.trips(since, today)) }.getOrElse { UpcomingData(emptyList(), emptyList()) }
    }

    private fun loadStarred() {
        val keys = stars.keys
        val list = runCatching { store.starredMessages(keys) }.getOrElse { return }
        _starred.value = list
        // Only after a good read, so a failed query never wipes the stars.
        stars.retain(list.map { it.starKey }.toSet() + (stars.keys - keys))
    }

    fun open(threadId: Long) {
        openThread = threadId
        _messages.value = emptyList()
        // Reading the chat clears its notification, however the chat was opened.
        androidx.core.app.NotificationManagerCompat.from(getApplication())
            .cancel(app.sandesh.notify.Notifications.idFor(threadId))
        viewModelScope.launch(Dispatchers.IO) {
            store.markThreadRead(threadId)
            _messages.value = store.messages(threadId)
        }
    }

    fun close() {
        openThread = null
    }

    /** Plain texts to one person go as SMS; photos and group messages go as MMS. */
    fun send(address: String, text: String, subId: Int?, image: Uri? = null) {
        val recipients = splitRecipients(address)
        viewModelScope.launch(Dispatchers.IO) {
            if (image != null || recipients.size > 1) MmsSender.send(getApplication(), recipients, text, image, subId)
            else recipients.firstOrNull()?.let { SmsSender.send(getApplication(), it, text, subId) }
        }
    }

    /** Block the sender (Android then drops their SMS and calls) and remove the conversation. */
    fun block(address: String, threadId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            if (app.sandesh.data.Blocking.block(getApplication(), address)) {
                removeThreads(listOf(threadId)) // only once the block has really taken effect
            } else {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(getApplication(), "Couldn't block this sender on this phone", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun deleteThreads(ids: Collection<Long>) {
        // Undo waits for this very move, however long copying a big chat takes.
        lastDelete = viewModelScope.async(Dispatchers.IO) { removeThreads(ids) }
    }

    fun deleteMessages(messages: Collection<Message>) {
        val thread = openThread
        viewModelScope.launch(Dispatchers.IO) {
            if (useBin() && thread != null) {
                toBin { listOfNotNull(bin.moveMessages(store, messages, store.addressOf(thread))) } ?: return@launch
            } else {
                store.deleteMessages(messages)
            }
            openThread?.let { _messages.value = store.messages(it) }
        }
    }

    private fun useBin() = prefs.isOn(app.sandesh.settings.Feature.RECENTLY_DELETED)

    /** Deletes whole chats: into Recently deleted when that's on, otherwise for good. */
    /** Returns the Recently deleted batches it made (none when deleting for good, or on failure). */
    private suspend fun removeThreads(ids: Collection<Long>): List<Long> {
        if (useBin()) return toBin { bin.moveThreads(store, ids) }.orEmpty()
        ids.forEach { store.deleteThread(it) }
        return emptyList()
    }

    /** Runs a move into Recently deleted. If the copy fails nothing is deleted, and the user is told. */
    private suspend fun toBin(move: () -> List<Long>): List<Long>? {
        val batches = runCatching(move).getOrElse {
            android.util.Log.w("SandeshBin", "couldn't move to Recently deleted", it)
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(getApplication(), "Couldn't delete: there may not be enough space on the phone", android.widget.Toast.LENGTH_LONG).show()
            }
            return null
        }
        loadDeleted()
        return batches
    }

    fun loadDeleted() {
        viewModelScope.launch(Dispatchers.IO) {
            val overrides = app.sandesh.data.SavedOverrides.get(getApplication())
            _deleted.value = runCatching { bin.list { address, body -> overrides.classify(address, body) } }.getOrElse { emptyList() }
        }
    }

    /** Puts deleted chats back where they were, with their original dates. */
    fun restoreDeleted(batches: Collection<Long>) {
        viewModelScope.launch(Dispatchers.IO) {
            val n = runCatching { bin.restore(batches) }.getOrElse { 0 }
            if (n == 0) kotlinx.coroutines.withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(getApplication(), "Couldn't put that back", android.widget.Toast.LENGTH_LONG).show()
            }
            loadDeleted()
        }
    }

    /** Undoes the last delete, from the snackbar. */
    fun undoDelete() {
        val pending = lastDelete ?: return
        lastDelete = null
        viewModelScope.launch(Dispatchers.IO) {
            val batches = pending.await()
            if (batches.isNotEmpty()) restoreDeleted(batches)
        }
    }

    fun deleteForever(batches: Collection<Long>) {
        viewModelScope.launch(Dispatchers.IO) { runCatching { bin.deleteForever(batches) }; loadDeleted() }
    }

    fun emptyDeleted() {
        viewModelScope.launch(Dispatchers.IO) { runCatching { bin.empty() }; loadDeleted() }
    }

    fun markRead(ids: Collection<Long>) {
        viewModelScope.launch(Dispatchers.IO) { ids.forEach { store.markThreadRead(it) } }
    }

    /** What the last "Move to category" changed, so the snackbar can undo it. */
    private var lastMove: Map<String, app.sandesh.core.CategoryOverride?>? = null

    /** Puts these chats' senders in [to] from now on, or back to automatic sorting when null. */
    fun moveToCategory(chats: Collection<Conversation>, to: app.sandesh.core.Category?) {
        val moves = chats.map { it.address to it.category }
        viewModelScope.launch(Dispatchers.IO) {
            lastMove = app.sandesh.data.SavedOverrides.move(getApplication(), moves, to)
            reload()
        }
    }

    fun undoMove() {
        val before = lastMove ?: return
        lastMove = null
        viewModelScope.launch(Dispatchers.IO) {
            app.sandesh.data.SavedOverrides.restore(getApplication(), before)
            reload()
        }
    }

    /** What the last spam move changed, so the snackbar can undo it. */
    @Volatile private var lastSpam: Map<String, app.sandesh.data.SpamFilter.Mark>? = null

    /** Puts these senders back in the inbox and never flags them again. */
    fun markNotSpam(addresses: Collection<String>) = changeSpam { it.markNotSpam(addresses) }

    /** Hides these senders' chats in the Spam folder, silently, from now on. */
    fun reportSpam(addresses: Collection<String>, threadIds: Collection<Long> = emptyList()) {
        // Spam is silent: take down what these chats already put in the notification shade.
        val nm = androidx.core.app.NotificationManagerCompat.from(getApplication())
        threadIds.forEach { nm.cancel(app.sandesh.notify.Notifications.idFor(it)) }
        changeSpam { it.report(addresses) }
    }

    private fun changeSpam(change: (app.sandesh.data.SpamFilter) -> Map<String, app.sandesh.data.SpamFilter.Mark>) {
        viewModelScope.launch(Dispatchers.IO) {
            lastSpam = change(app.sandesh.data.SpamFilter.get(getApplication()))
            reload()
        }
    }

    fun undoSpam() {
        viewModelScope.launch(Dispatchers.IO) {
            val before = lastSpam ?: return@launch
            lastSpam = null
            app.sandesh.data.SpamFilter.get(getApplication()).restore(before)
            reload()
        }
    }

    fun cleanUpOldOtps() {
        viewModelScope.launch(Dispatchers.IO) {
            app.sandesh.data.OtpCleanupTask.run(getApplication())
            app.sandesh.data.RecentlyDeleted.purge(getApplication())
        }
    }

    /** Re-arms the daily bill check and posts any reminder that is due today. */
    fun checkBills() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastBills != 0L && now - lastBills < BILLS_EVERY_MS) return
        lastBills = now
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { app.sandesh.notify.BillReminders.schedule(getApplication()) }
                .onFailure { android.util.Log.w("SandeshBills", "couldn't schedule", it) }
            app.sandesh.notify.BillReminders.check(getApplication())
        }
    }

    fun delete(threadId: Long) {
        viewModelScope.launch(Dispatchers.IO) { removeThreads(listOf(threadId)) }
    }

    /** Thread id for a new conversation with [address] (created if needed). */
    suspend fun threadIdFor(address: String): Long? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        // Android refuses addresses it can't make sense of; stay put instead of crashing.
        runCatching { store.threadIdFor(address) }.getOrNull()
    }

    override fun onCleared() {
        getApplication<Application>().contentResolver.unregisterContentObserver(observer)
        getApplication<Application>().contentResolver.unregisterContentObserver(contactsObserver)
    }

    private companion object {
        const val TAG = "SandeshPerf"
        /** The bill check reads two months of SMS, and a daily alarm runs it too; hourly on resume is plenty. */
        const val BILLS_EVERY_MS = 60 * 60_000L
        @Volatile var lastBills = 0L
    }
}

package app.sandesh.ui

import android.app.Application
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.sandesh.data.Contacts
import app.sandesh.data.Conversation
import app.sandesh.data.DeletedChat
import app.sandesh.data.MaintenanceJobService
import app.sandesh.data.Message
import app.sandesh.data.MessageStore
import app.sandesh.data.RecentlyDeleted
import app.sandesh.data.SandeshIndex
import app.sandesh.data.Starred
import app.sandesh.data.splitRecipients
import app.sandesh.data.starKey
import app.sandesh.notify.Notifications
import app.sandesh.settings.Prefs
import app.sandesh.sms.MmsSender
import app.sandesh.sms.SmsSender
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Holds what the screens show, backed by [SandeshIndex] (a local SQLite + FTS4 mirror of
 * Android's Telephony provider) with debounced ContentObserver sync so bulk changes never
 * trigger query storms.
 */
class InboxViewModel(app: Application) : AndroidViewModel(app) {
    private val store = MessageStore(app)
    private val index by lazy { SandeshIndex.get(app) }
    private val syncMutex = Mutex()

    private val _conversations = MutableStateFlow<List<Conversation>?>(null)
    val conversations: StateFlow<List<Conversation>?> = _conversations

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages

    /** Bumps after every index sync so Finance/Accounts can refresh live on incoming bank SMS. */
    private val _indexRevision = MutableStateFlow(0)
    val indexRevision: StateFlow<Int> = _indexRevision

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
    private var lastDelete: Deferred<List<Long>>? = null
    /** What the last "Move to category" changed, so the snackbar can undo it without racing IO/Main. */
    private var lastMove: Deferred<Map<String, app.sandesh.core.CategoryOverride?>>? = null

    @Volatile private var openThread: Long? = null
    private var openJob: Job? = null
    private var debounceJob: Job? = null

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = scheduleReload(debounceMs = 180L)
    }

    init {
        Contacts.warmUp(app)
        // Covers both SMS and MMS changes; debounced so bulk operations coalesce into one sync.
        runCatching {
            app.contentResolver.registerContentObserver(Telephony.MmsSms.CONTENT_URI, true, observer)
            app.contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
        }
        reload()
    }

    fun reload(reclassifyOnly: Boolean = false) = scheduleReload(debounceMs = 0L, reclassifyOnly = reclassifyOnly)

    private fun scheduleReload(debounceMs: Long, reclassifyOnly: Boolean = false) {
        debounceJob?.cancel()
        debounceJob = viewModelScope.launch(Dispatchers.IO) {
            if (debounceMs > 0) delay(debounceMs)
            syncMutex.withLock {
                try {
                    if (reclassifyOnly && index.isPopulated()) {
                        index.reclassify()
                        _conversations.value = index.conversations()
                    } else {
                        _conversations.value = store.conversations()
                    }
                    _indexRevision.value++
                    loadStarred()
                    if (_upcoming.value != null) readUpcoming()
                    val current = openThread
                    if (current != null) {
                        val threadMsgs = runCatching { store.messages(current) }.getOrNull()
                        if (threadMsgs != null && openThread == current) {
                            _messages.value = threadMsgs
                        }
                    }
                } catch (e: SecurityException) {
                    // Not the default SMS app (yet, or any more): nothing to show.
                    _conversations.value = emptyList()
                } catch (t: Throwable) {
                    android.util.Log.w("SandeshInbox", "reload failed", t)
                }
            }
        }
    }

    /** Searches every message body via local FTS4 index, not just each conversation's latest one. */
    fun search(query: String) {
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchHits.value = null
            _found.value = emptyList()
            return
        }
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(150) // wait until typing pauses; FTS4 itself is sub-10ms
            val hits = runCatching { store.searchMessages(query) }.getOrDefault(emptyList())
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
        _upcoming.value = runCatching { UpcomingData(store.bills(since), store.trips(since, today)) }
            .getOrElse { UpcomingData(emptyList(), emptyList()) }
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
        openJob?.cancel()
        // Reading the chat clears its notification, however the chat was opened.
        Notifications.cancelThread(getApplication(), threadId)
        openJob = viewModelScope.launch(Dispatchers.IO) {
            runCatching { store.markThreadRead(threadId) }
            val loaded = runCatching { store.messages(threadId) }.getOrDefault(emptyList())
            if (openThread == threadId) _messages.value = loaded
        }
    }

    fun close() {
        openThread = null
        openJob?.cancel()
    }

    /** Plain texts to one person go as SMS; photos and group messages go as MMS. */
    fun send(address: String, text: String, subId: Int?, image: Uri? = null) {
        val recipients = splitRecipients(address)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                if (image != null || recipients.size > 1) MmsSender.send(getApplication(), recipients, text, image, subId)
                else recipients.firstOrNull()?.let { SmsSender.send(getApplication(), it, text, subId) }
            }.onFailure { android.util.Log.w("SandeshSend", "send failed", it) }
        }
    }

    /** Block the sender (Android then drops their SMS and calls) and remove the conversation. */
    fun block(address: String, threadId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            if (app.sandesh.data.Blocking.block(getApplication(), address)) {
                removeThreads(listOf(threadId)) // only once the block has really taken effect
            } else {
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(getApplication(), "Couldn't block this sender on this phone", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** Deletes threads and invokes [onMovedToBin] on Main only if moving into Recently deleted actually succeeded. */
    fun deleteThreads(ids: Collection<Long>, onMovedToBin: ((Int) -> Unit)? = null) {
        val job = viewModelScope.async(Dispatchers.IO) { removeThreads(ids) }
        lastDelete = job
        if (onMovedToBin != null && useBin()) {
            viewModelScope.launch {
                val batches = runCatching { job.await() }.getOrDefault(emptyList())
                if (batches.isNotEmpty()) onMovedToBin(batches.size)
            }
        }
    }

    fun deleteMessages(messages: Collection<Message>) {
        val thread = openThread
        viewModelScope.launch(Dispatchers.IO) {
            if (useBin() && thread != null) {
                toBin { listOfNotNull(bin.moveMessages(store, messages, store.addressOf(thread))) } ?: return@launch
            } else {
                runCatching { store.deleteMessages(messages) }
            }
            val current = openThread
            if (current != null) {
                val updated = runCatching { store.messages(current) }.getOrNull()
                if (updated != null && openThread == current) _messages.value = updated
            }
        }
    }

    private fun useBin() = prefs.isOn(app.sandesh.settings.Feature.RECENTLY_DELETED)

    /** Deletes whole chats: into Recently deleted when that's on, otherwise for good. */
    private suspend fun removeThreads(ids: Collection<Long>): List<Long> {
        if (useBin()) return toBin { bin.moveThreads(store, ids) }.orEmpty()
        ids.forEach { runCatching { store.deleteThread(it) } }
        return emptyList()
    }

    /** Runs a move into Recently deleted. If the copy fails nothing is deleted, and the user is told. */
    private suspend fun toBin(move: () -> List<Long>): List<Long>? {
        val batches = runCatching(move).getOrElse {
            android.util.Log.w("SandeshBin", "couldn't move to Recently deleted", it)
            withContext(Dispatchers.Main) {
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
            if (n == 0) withContext(Dispatchers.Main) {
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
            val batches = runCatching { pending.await() }.getOrDefault(emptyList())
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
        viewModelScope.launch(Dispatchers.IO) { ids.forEach { runCatching { store.markThreadRead(it) } } }
    }

    /** Puts these chats' senders in [to] from now on, or back to automatic sorting when null. */
    fun moveToCategory(chats: Collection<Conversation>, to: app.sandesh.core.Category?) {
        val moves = chats.map { it.address to it.category }
        lastMove = viewModelScope.async(Dispatchers.IO) {
            val before = app.sandesh.data.SavedOverrides.move(getApplication(), moves, to)
            reload(reclassifyOnly = true)
            before
        }
    }

    fun undoMove() {
        val pending = lastMove ?: return
        lastMove = null
        viewModelScope.launch(Dispatchers.IO) {
            val before = runCatching { pending.await() }.getOrNull() ?: return@launch
            app.sandesh.data.SavedOverrides.restore(getApplication(), before)
            reload(reclassifyOnly = true)
        }
    }

    /** Puts these senders back in the inbox and never flags them again. */
    fun markNotSpam(addresses: Collection<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            app.sandesh.data.SpamFilter.get(getApplication()).markNotSpam(addresses)
            reload(reclassifyOnly = true)
        }
    }

    fun reportSpam(addresses: Collection<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            app.sandesh.data.SpamFilter.get(getApplication()).report(addresses)
            reload(reclassifyOnly = true)
        }
    }

    fun scheduleMaintenance() {
        MaintenanceJobService.enqueue(getApplication(), checkBills = false)
    }

    /** Re-arms the daily bill check and posts any reminder that is due today. */
    fun checkBills() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { app.sandesh.notify.BillReminders.schedule(getApplication()) }
                .onFailure { android.util.Log.w("SandeshBills", "couldn't schedule", it) }
            runCatching { app.sandesh.notify.BillReminders.check(getApplication()) }
        }
    }

    fun delete(threadId: Long) {
        viewModelScope.launch(Dispatchers.IO) { removeThreads(listOf(threadId)) }
    }

    /** Thread id for a new conversation with [address] (created if needed). */
    suspend fun threadIdFor(address: String): Long? = withContext(Dispatchers.IO) {
        // Android refuses addresses it can't make sense of; stay put instead of crashing.
        runCatching { store.threadIdFor(address) }.getOrNull()
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().contentResolver.unregisterContentObserver(observer) }
    }
}

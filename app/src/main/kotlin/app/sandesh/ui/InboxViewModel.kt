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
import app.sandesh.data.Drafts
import app.sandesh.data.MaintenanceJobService
import app.sandesh.data.Message
import app.sandesh.data.MessageStore
import app.sandesh.data.RecentlyDeleted
import app.sandesh.data.SandeshIndex
import app.sandesh.data.Starred
import app.sandesh.data.splitRecipients
import app.sandesh.data.starKey
import app.sandesh.data.InboxSnapshot
import app.sandesh.data.FinanceCache
import app.sandesh.notify.Notifications
import app.sandesh.settings.Prefs
import app.sandesh.sms.MmsSender
import app.sandesh.sms.SmsSender
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** [text] to [address] that never made it into the chat. */
class Unsent(val address: String, val text: String)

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

    /** What a delete took: its batches in Recently deleted, and the half-written replies by address. */
    private class DeletedChats(val batches: List<Long>, val drafts: Map<String, String>)
    /** What the last delete took, so the snackbar can undo it. */
    private var lastDelete: Deferred<DeletedChats>? = null
    private val drafts = Drafts.get(app)
    private val _unsent = MutableStateFlow<Unsent?>(null)
    /** Words that couldn't be sent and so aren't in the chat, for the message box to take back. */
    val unsent: StateFlow<Unsent?> = _unsent
    fun unsentShown() { _unsent.value = null }
    /** The chat was deleted or blocked before its words were shown: a new chat there mustn't get them. */
    private fun forgetUnsent(address: String) { _unsent.value?.let { if (it.address == address) _unsent.compareAndSet(it, null) } }
    /** What the last "Move to category" changed, so the snackbar can undo it without racing IO/Main. */
    private var lastMove: Deferred<Map<String, app.sandesh.core.CategoryOverride?>>? = null

    @Volatile private var openThread: Long? = null
    private var openJob: Job? = null
    private val snapshot = InboxSnapshot(app)

    /**
     * Reload requests. One SMS change makes Android ping both observers below, and opening the
     * app asks again on resume; a conflated channel turns any burst into one sync now and at
     * most one more after it, instead of several syncs of the index running at once.
     */
    private val reloads = Channel<Unit>(Channel.CONFLATED)
    /** False when only spam or tab choices changed: the index re-sorts itself without reading the SMS database. */
    @Volatile private var fullReload = true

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
        Contacts.warmUp(app)
        // Covers both SMS and MMS changes.
        runCatching {
            app.contentResolver.registerContentObserver(Telephony.MmsSms.CONTENT_URI, true, observer)
            app.contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
        }
        runCatching { app.contentResolver.registerContentObserver(android.provider.ContactsContract.Contacts.CONTENT_URI, true, contactsObserver) }
        viewModelScope.launch(Dispatchers.IO) {
            var first = true
            for (r in reloads) {
                load()
                if (first) {
                    first = false
                    // Once the inbox is up, quietly read this month's Finance so that tab opens ready.
                    viewModelScope.launch(Dispatchers.IO) { delay(1_500); FinanceCache.warmUp(getApplication()) }
                }
            }
        }
        reload()
    }

    /** Reads the inbox again. [reclassifyOnly]: only spam or tab choices changed, so skip the SMS database. */
    fun reload(reclassifyOnly: Boolean = false) {
        if (!reclassifyOnly) fullReload = true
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
        if (spamSettings != null && spamSettings != now) reload(reclassifyOnly = true)
        spamSettings = now
    }

    private fun load() {
        try {
            val start = android.os.SystemClock.elapsedRealtime()
            lastLoadAt = start
            val full = fullReload
            fullReload = false
            val list = if (!full && index.isPopulated()) {
                index.reclassify()
                index.conversations()
            } else {
                store.conversations()
            }
            _conversations.value = list
            _indexRevision.value++
            android.util.Log.i(TAG, "inbox loaded: ${list.size} chats in ${android.os.SystemClock.elapsedRealtime() - start} ms")
            snapshot.write(list)
            loadStarred()
            if (_upcoming.value != null) readUpcoming()
            val current = openThread
            if (current != null) {
                val threadMsgs = runCatching { store.messages(current) }.getOrNull()
                // StateFlow skips a value equal to the one it has, so an unchanged chat isn't redrawn.
                if (threadMsgs != null && openThread == current) _messages.value = threadMsgs
            }
        } catch (e: SecurityException) {
            // Not the default SMS app (yet, or any more): nothing to show, and nothing kept.
            _conversations.value = emptyList()
            snapshot.clear()
        } catch (e: Exception) {
            // One bad read must not stop every later reload.
            android.util.Log.w(TAG, "inbox load failed", e)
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
            val hits = runCatching { store.searchMessages(query, cancelled = { !isActive }) }.getOrDefault(emptyList())
            ensureActive() // the user typed on or closed the search: these are no longer the results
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
            val started = android.os.SystemClock.elapsedRealtime()
            // Messages first, so the chat shows at once. Marking it read writes to Android's SMS
            // store and that write wakes the inbox observer; done first, it held the chat back.
            // Shown as read, since it's about to be: the reload that marking it read sets off then
            // finds the same list and the chat isn't redrawn.
            val loaded = runCatching { store.messages(threadId) }.getOrDefault(emptyList())
                .map { if (it.read) it else it.copy(read = true) }
            if (openThread == threadId) _messages.value = loaded
            android.util.Log.i(TAG, "chat loaded: ${loaded.size} messages in ${android.os.SystemClock.elapsedRealtime() - started} ms")
            runCatching { store.markThreadRead(threadId) }
        }
    }

    /**
     * The chat on screen came back in front (the phone was unlocked, or another app closed): what
     * arrived meanwhile is being read now. A chat that is only just opening is left to [open].
     */
    fun backInFront(threadId: Long) {
        if (openThread != threadId) return
        Notifications.cancelThread(getApplication(), threadId)
        viewModelScope.launch(Dispatchers.IO) { runCatching { store.markThreadRead(threadId) } }
    }

    fun close() {
        openThread = null
        openJob?.cancel()
    }

    /** Sends a message that failed again, from the SIM picked now; it moves to the end of the chat. */
    fun resend(address: String, message: Message, subId: Int?) {
        if (!message.isFailed) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                if (message.isMms) MmsSender.resend(getApplication(), splitRecipients(address), message, subId)
                else SmsSender.send(getApplication(), message.address.ifBlank { address }, message.body, subId, replaces = message.id)
            }.onFailure { android.util.Log.w("SandeshSend", "resend failed", it) }
            // Show it now: the reload this sets off rebuilds the index first, which is slow on a full phone.
            refreshOpenChat()
        }
    }

    private fun refreshOpenChat() {
        val current = openThread ?: return
        val updated = runCatching { store.messages(current) }.getOrNull()
        if (updated != null && openThread == current) _messages.value = updated
    }

    /** Plain texts to one person go as SMS; photos and group messages go as MMS. */
    fun send(address: String, text: String, subId: Int?, image: Uri? = null) {
        val recipients = splitRecipients(address)
        viewModelScope.launch(Dispatchers.IO) {
            val saved = runCatching {
                if (image != null || recipients.size > 1) MmsSender.send(getApplication(), recipients, text, image, subId)
                else recipients.firstOrNull()?.let { SmsSender.send(getApplication(), it, text, subId) } ?: false
            }.onFailure { android.util.Log.w("SandeshSend", "send failed", it) }.getOrDefault(false)
            // The photo couldn't be read, say. The words were cleared on Send, so give them back.
            if (!saved && text.isNotBlank()) {
                if (drafts.of(address) == null) drafts.save(address, text)
                _unsent.value = Unsent(address, text)
            }
        }
    }

    /** Block the sender (see [app.sandesh.data.Blocking]) and remove the conversation. */
    fun block(address: String, threadId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            if (app.sandesh.data.Blocking.block(getApplication(), address).also { if (it) { drafts.save(address, ""); forgetUnsent(address) } }) {
                removeThreads(listOf(threadId)) // only once the block has really taken effect
                // A business's chats under its other IDs go to Spam. A full reload, as a chat has gone too.
                if (app.sandesh.data.SpamFilter.isBusiness(address)) reload()
            } else {
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(getApplication(), "Couldn't block this sender on this phone", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** Lets a blocked business back in, whichever of its sender IDs was blocked. */
    fun unblockBusiness(address: String) {
        viewModelScope.launch(Dispatchers.IO) {
            app.sandesh.data.SpamFilter.get(getApplication()).unblock(address)
            reload(reclassifyOnly = true)
        }
    }

    /** Deletes threads and invokes [onMovedToBin] on Main only if moving into Recently deleted actually succeeded. */
    fun deleteThreads(ids: Collection<Long>, onMovedToBin: ((Int) -> Unit)? = null) {
        val job = viewModelScope.async(Dispatchers.IO) { removeChats(ids) }
        lastDelete = job
        if (onMovedToBin != null && useBin()) {
            viewModelScope.launch {
                val batches = runCatching { job.await().batches }.getOrDefault(emptyList())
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
            refreshOpenChat()
        }
    }

    private fun useBin() = prefs.isOn(app.sandesh.settings.Feature.RECENTLY_DELETED)

    /** Deletes whole chats: into Recently deleted when that's on, otherwise for good. */
    private suspend fun removeThreads(ids: Collection<Long>): List<Long> {
        // After the delete: a chat that couldn't be deleted keeps its notification.
        val clear = { id: Long -> Notifications.cancelThread(getApplication(), id) }
        if (useBin()) return toBin { bin.moveThreads(store, ids) }?.also { ids.forEach(clear) }.orEmpty()
        ids.forEach { id -> runCatching { store.deleteThread(id) }.onSuccess { clear(id) } }
        return emptyList()
    }

    /** [removeThreads], and the half-written replies with them; Undo brings both back. */
    private suspend fun removeChats(ids: Collection<Long>): DeletedChats {
        // Read first: once a chat is gone, so is who it was with.
        val written = ids.mapNotNull { id ->
            val address = runCatching { store.addressOf(id) }.getOrDefault("")
            drafts.of(address)?.let { Triple(id, address, it) }
        }
        val batches = removeThreads(ids)
        // A chat that couldn't be deleted keeps its draft.
        val gone = written.filter { (id) -> runCatching { store.messages(id).isEmpty() }.getOrDefault(false) }
            .associate { (_, address, text) -> address to text }
        gone.keys.forEach { drafts.save(it, ""); forgetUnsent(it) }
        return DeletedChats(batches, gone)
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
        viewModelScope.launch(Dispatchers.IO) { putBack(batches) }
    }

    /** Whether anything came back. */
    private suspend fun putBack(batches: Collection<Long>): Boolean {
        val n = runCatching { bin.restore(batches) }.getOrElse { 0 }
        if (n == 0) withContext(Dispatchers.Main) {
            android.widget.Toast.makeText(getApplication(), "Couldn't put that back", android.widget.Toast.LENGTH_LONG).show()
        }
        loadDeleted()
        return n > 0
    }

    /** Undoes the last delete, from the snackbar. */
    fun undoDelete() {
        val pending = lastDelete ?: return
        lastDelete = null
        viewModelScope.launch(Dispatchers.IO) {
            val deleted = runCatching { pending.await() }.getOrNull() ?: return@launch
            if (deleted.batches.isNotEmpty() && putBack(deleted.batches)) {
                deleted.drafts.forEach { (address, text) -> if (drafts.of(address) == null) drafts.save(address, text) }
            }
        }
    }

    fun deleteForever(batches: Collection<Long>) {
        viewModelScope.launch(Dispatchers.IO) { runCatching { bin.deleteForever(batches) }; loadDeleted() }
    }

    fun emptyDeleted() {
        viewModelScope.launch(Dispatchers.IO) { runCatching { bin.empty() }; loadDeleted() }
    }

    fun markRead(ids: Collection<Long>) {
        viewModelScope.launch(Dispatchers.IO) {
            ids.forEach {
                // Or the next text's notification would show these again as new.
                Notifications.cancelThread(getApplication(), it)
                runCatching { store.markThreadRead(it) }
            }
        }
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

    /** What the last spam move changed, so the snackbar can undo it. */
    @Volatile private var lastSpam: Map<String, app.sandesh.data.SpamFilter.Mark>? = null

    /** Puts these senders back in the inbox and never flags them again. */
    fun markNotSpam(addresses: Collection<String>) = changeSpam { it.markNotSpam(addresses) }

    /** Hides these senders' chats in the Spam folder, silently, from now on. */
    fun reportSpam(addresses: Collection<String>, threadIds: Collection<Long> = emptyList()) {
        // Spam is silent: take down what these chats already put in the notification shade.
        threadIds.forEach { Notifications.cancelThread(getApplication(), it) }
        changeSpam { it.report(addresses) }
    }

    private fun changeSpam(change: (app.sandesh.data.SpamFilter) -> Map<String, app.sandesh.data.SpamFilter.Mark>) {
        viewModelScope.launch(Dispatchers.IO) {
            lastSpam = change(app.sandesh.data.SpamFilter.get(getApplication()))
            reload(reclassifyOnly = true)
        }
    }

    fun undoSpam() {
        viewModelScope.launch(Dispatchers.IO) {
            val before = lastSpam ?: return@launch
            lastSpam = null
            app.sandesh.data.SpamFilter.get(getApplication()).restore(before)
            reload(reclassifyOnly = true)
        }
    }

    /** Old OTPs, the 30-day Recently deleted purge: run as a background job, off the app's own threads. */
    fun scheduleMaintenance() {
        MaintenanceJobService.enqueue(getApplication(), checkBills = false)
    }

    /** Re-arms the daily bill check and posts any reminder that is due today. */
    fun checkBills() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastBills != 0L && now - lastBills < BILLS_EVERY_MS) return
        lastBills = now
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { app.sandesh.notify.BillReminders.schedule(getApplication()) }
                .onFailure { android.util.Log.w("SandeshBills", "couldn't schedule", it) }
            runCatching { app.sandesh.notify.BillReminders.check(getApplication()) }
        }
    }

    fun delete(threadId: Long) {
        viewModelScope.launch(Dispatchers.IO) { removeChats(listOf(threadId)) }
    }

    /** Thread id for a new conversation with [address] (created if needed). */
    suspend fun threadIdFor(address: String): Long? = withContext(Dispatchers.IO) {
        // Android refuses addresses it can't make sense of; stay put instead of crashing.
        runCatching { store.threadIdFor(address) }.getOrNull()
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().contentResolver.unregisterContentObserver(observer) }
        runCatching { getApplication<Application>().contentResolver.unregisterContentObserver(contactsObserver) }
    }

    private companion object {
        const val TAG = "SandeshPerf"
        /** The bill check reads two months of SMS, and a daily alarm runs it too; hourly on resume is plenty. */
        const val BILLS_EVERY_MS = 60 * 60_000L
        @Volatile var lastBills = 0L
    }
}

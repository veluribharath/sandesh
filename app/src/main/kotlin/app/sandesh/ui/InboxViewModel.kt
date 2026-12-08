package app.sandesh.ui

import android.app.Application
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import app.sandesh.Screen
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
import app.sandesh.settings.Prefs
import app.sandesh.sms.MmsSender
import app.sandesh.sms.SmsSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Holds what the screens show and reloads it whenever the SMS database changes
 * (new message arrives, a send finishes, another app deletes something...).
 */
class InboxViewModel(app: Application) : AndroidViewModel(app) {
    /**
     * Which screen is showing. Kept here rather than in MainActivity so turning the phone,
     * a dark-mode switch or a font change (which rebuild the activity) don't send you back
     * to the inbox.
     */
    var screen by mutableStateOf<Screen>(Screen.Inbox)

    /** A link or notification that arrived before Sandesh was the default SMS app. */
    var pendingIntent: android.content.Intent? = null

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

    private var openThread: Long? = null
    private var reloadJob: Job? = null

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = reload()
    }

    init {
        // Covers both SMS and MMS changes.
        app.contentResolver.registerContentObserver(Telephony.MmsSms.CONTENT_URI, true, observer)
        app.contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
        reload()
    }

    fun reload() {
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                _conversations.value = store.conversations()
                loadStarred()
                if (_upcoming.value != null) readUpcoming()
                openThread?.let { _messages.value = store.messages(it) }
            } catch (e: SecurityException) {
                // Not the default SMS app (yet, or any more): nothing to show.
                _conversations.value = emptyList()
            }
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

    /** Puts these senders back in the inbox and never flags them again. */
    fun markNotSpam(addresses: Collection<String>) {
        viewModelScope.launch(Dispatchers.IO) { app.sandesh.data.SpamFilter.get(getApplication()).markNotSpam(addresses); reload() }
    }

    fun reportSpam(addresses: Collection<String>) {
        viewModelScope.launch(Dispatchers.IO) { app.sandesh.data.SpamFilter.get(getApplication()).report(addresses); reload() }
    }

    fun cleanUpOldOtps() {
        viewModelScope.launch(Dispatchers.IO) {
            app.sandesh.data.OtpCleanupTask.run(getApplication())
            app.sandesh.data.RecentlyDeleted.purge(getApplication())
        }
    }

    /** Re-arms the daily bill check and posts any reminder that is due today. */
    fun checkBills() {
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
    }
}

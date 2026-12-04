package app.sandesh.ui

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.sandesh.data.Conversation
import app.sandesh.data.Message
import app.sandesh.data.MessageStore
import app.sandesh.sms.SmsSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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

    private var openThread: Long? = null
    private var reloadJob: Job? = null

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = reload()
    }

    init {
        app.contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
        reload()
    }

    fun reload() {
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch(Dispatchers.IO) {
            _conversations.value = store.conversations()
            openThread?.let { _messages.value = store.messages(it) }
        }
    }

    fun open(threadId: Long) {
        openThread = threadId
        _messages.value = emptyList()
        viewModelScope.launch(Dispatchers.IO) {
            store.markThreadRead(threadId)
            _messages.value = store.messages(threadId)
        }
    }

    fun close() {
        openThread = null
    }

    fun send(address: String, text: String, subId: Int?) {
        viewModelScope.launch(Dispatchers.IO) { SmsSender.send(getApplication(), address, text, subId) }
    }

    fun delete(threadId: Long) {
        viewModelScope.launch(Dispatchers.IO) { store.deleteThread(threadId) }
    }

    /** Thread id for a new conversation with [address] (created if needed). */
    suspend fun threadIdFor(address: String): Long = kotlinx.coroutines.withContext(Dispatchers.IO) { store.threadIdFor(address) }

    override fun onCleared() {
        getApplication<Application>().contentResolver.unregisterContentObserver(observer)
    }
}

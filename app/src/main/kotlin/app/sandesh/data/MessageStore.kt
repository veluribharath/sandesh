package app.sandesh.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import app.sandesh.core.Category
import app.sandesh.core.Classifier

/** One SMS in a conversation. */
data class Message(
    val id: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val date: Long,
    val type: Int,      // Telephony.Sms.MESSAGE_TYPE_INBOX / SENT / OUTBOX / FAILED ...
    val status: Int,    // Telephony.Sms.STATUS_COMPLETE when delivered
    val read: Boolean,
) {
    val isIncoming get() = type == Telephony.Sms.MESSAGE_TYPE_INBOX
}

/** One row in the conversation list. */
data class Conversation(
    val threadId: Long,
    val address: String,
    val snippet: String,
    val date: Long,
    val unread: Int,
    val category: Category,
)

/**
 * Talks to Android's shared SMS database (the "Telephony provider").
 *
 * As the default SMS app, Sandesh is the only app allowed to *write* there:
 * it must save every incoming message itself and record what it sends.
 * Google Messages reads the same database, so switching back loses nothing.
 */
class MessageStore(private val context: Context) {
    private val resolver get() = context.contentResolver

    private val projection = arrayOf(
        Telephony.Sms._ID,
        Telephony.Sms.THREAD_ID,
        Telephony.Sms.ADDRESS,
        Telephony.Sms.BODY,
        Telephony.Sms.DATE,
        Telephony.Sms.TYPE,
        Telephony.Sms.STATUS,
        Telephony.Sms.READ,
    )

    /** Newest message of each conversation, sorted newest first. */
    fun conversations(scanLimit: Int = 8000): List<Conversation> {
        val latest = LinkedHashMap<Long, Message>()
        val unread = HashMap<Long, Int>()
        query(null, null, "${Telephony.Sms.DATE} DESC", scanLimit) { m ->
            if (m.threadId !in latest) latest[m.threadId] = m
            if (m.isIncoming && !m.read) unread[m.threadId] = (unread[m.threadId] ?: 0) + 1
        }
        return latest.values.map { m ->
            Conversation(
                threadId = m.threadId,
                address = m.address,
                snippet = m.body,
                date = m.date,
                unread = unread[m.threadId] ?: 0,
                // A conversation's tab follows its sender and newest message.
                category = Classifier.classify(m.address, m.body),
            )
        }
    }

    fun messages(threadId: Long): List<Message> {
        val out = ArrayList<Message>()
        query("${Telephony.Sms.THREAD_ID} = ?", arrayOf(threadId.toString()), "${Telephony.Sms.DATE} ASC") { out += it }
        return out
    }

    fun search(text: String, limit: Int = 200): List<Message> {
        val out = ArrayList<Message>()
        query("${Telephony.Sms.BODY} LIKE ?", arrayOf("%$text%"), "${Telephony.Sms.DATE} DESC", limit) { out += it }
        return out
    }

    /** Save a message that just arrived. Returns its row in the SMS database. */
    fun insertIncoming(address: String, body: String, sentAt: Long, subId: Int?): Uri? {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
            put(Telephony.Sms.DATE_SENT, sentAt)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
            subId?.let { put(Telephony.Sms.SUBSCRIPTION_ID, it) }
        }
        return resolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
    }

    /** Record a message we're about to send, in the outbox. */
    fun insertOutgoing(address: String, body: String, subId: Int?): Uri? {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
            put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_PENDING)
            subId?.let { put(Telephony.Sms.SUBSCRIPTION_ID, it) }
        }
        return resolver.insert(Telephony.Sms.Outbox.CONTENT_URI, values)
    }

    fun markSent(uri: Uri) {
        // Only move out of the outbox: a late "OK" for one part must not hide a failed part.
        resolver.update(
            uri,
            ContentValues().apply { put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT) },
            "${Telephony.Sms.TYPE} = ?",
            arrayOf(Telephony.Sms.MESSAGE_TYPE_OUTBOX.toString()),
        )
    }

    fun markFailed(uri: Uri) {
        resolver.update(uri, ContentValues().apply { put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED) }, null, null)
    }

    fun markDelivered(uri: Uri, delivered: Boolean) {
        val status = if (delivered) Telephony.Sms.STATUS_COMPLETE else Telephony.Sms.STATUS_FAILED
        resolver.update(uri, ContentValues().apply { put(Telephony.Sms.STATUS, status) }, null, null)
    }

    fun markThreadRead(threadId: Long) {
        resolver.update(
            Telephony.Sms.CONTENT_URI,
            ContentValues().apply {
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
            },
            "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.READ} = 0",
            arrayOf(threadId.toString()),
        )
    }

    fun deleteThread(threadId: Long) {
        resolver.delete(Uri.withAppendedPath(Telephony.Sms.Conversations.CONTENT_URI, threadId.toString()), null, null)
    }

    fun threadIdFor(address: String): Long = Telephony.Threads.getOrCreateThreadId(context, address)

    private inline fun query(
        selection: String?,
        args: Array<String>?,
        sort: String,
        limit: Int = Int.MAX_VALUE,
        onRow: (Message) -> Unit,
    ) {
        resolver.query(Telephony.Sms.CONTENT_URI, projection, selection, args, sort)?.use { c ->
            val id = c.getColumnIndexOrThrow(Telephony.Sms._ID)
            val thread = c.getColumnIndexOrThrow(Telephony.Sms.THREAD_ID)
            val addr = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val body = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val date = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
            val type = c.getColumnIndexOrThrow(Telephony.Sms.TYPE)
            val status = c.getColumnIndexOrThrow(Telephony.Sms.STATUS)
            val read = c.getColumnIndexOrThrow(Telephony.Sms.READ)
            var n = 0
            while (n < limit && c.moveToNext()) {
                n++
                onRow(
                    Message(
                        id = c.getLong(id),
                        threadId = c.getLong(thread),
                        address = c.getString(addr).orEmpty(),
                        body = c.getString(body).orEmpty(),
                        date = c.getLong(date),
                        type = c.getInt(type),
                        status = c.getInt(status),
                        read = c.getInt(read) == 1,
                    )
                )
            }
        }
    }
}

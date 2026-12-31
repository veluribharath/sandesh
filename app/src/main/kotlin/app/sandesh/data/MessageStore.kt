package app.sandesh.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import app.sandesh.core.AttachmentLabel
import app.sandesh.core.Category
import app.sandesh.core.FinanceParser
import app.sandesh.core.OtpExtractor
import app.sandesh.core.Transaction

/** One SMS or MMS in a conversation. */
@androidx.compose.runtime.Immutable
data class Message(
    val id: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val date: Long,
    val type: Int,      // Telephony.Sms.MESSAGE_TYPE_INBOX / SENT / OUTBOX / FAILED ...
    val status: Int,    // Telephony.Sms.STATUS_COMPLETE when delivered
    val read: Boolean,
    val isMms: Boolean = false,
    val attachments: List<Attachment> = emptyList(),
) {
    val isIncoming get() = type == Telephony.Sms.MESSAGE_TYPE_INBOX
    /** Ours, and it didn't get there: it can be sent again. */
    val isFailed get() = !isIncoming && (type == Telephony.Sms.MESSAGE_TYPE_FAILED || status == Telephony.Sms.STATUS_FAILED)
    /** SMS and MMS ids overlap, so lists key on this instead. */
    val key get() = (if (isMms) "m" else "s") + id
}

/** A transaction plus where it came from, for the Finance screen. */
data class FinanceItem(val tx: Transaction, val date: Long, val threadId: Long, val address: String)

/** One row in the conversation list. Everything a row shows is worked out once, off the main thread. */
@androidx.compose.runtime.Immutable
data class Conversation(
    val threadId: Long,
    /** One address, or several joined by ", " for a group conversation. */
    val address: String,
    val snippet: String,
    val date: Long,
    val unread: Int,
    val category: Category,
    /** True when the user picked this chat's tab with "Move to category". */
    val overridden: Boolean = false,
    /** Why this chat is in the Spam folder, or null when it isn't. */
    val spamReason: String? = null,
    /** Contact names as the row shows them, or null to look them up when drawn (tests). */
    val name: String? = null,
    /** The code to show in big digits, for an OTP chat. */
    val otp: String? = if (category == Category.OTP) OtpExtractor.extract(snippet) else null,
    /** The amount chip, for a bank chat. */
    val tx: Transaction? = if (category == Category.TRANSACTIONS) FinanceParser.parse(address, snippet) else null,
) {
    val isSpam get() = spamReason != null
    val recipients: List<String> = address.split(", ").filter { it.isNotBlank() }
    val isGroup get() = recipients.size > 1
}

/** Lightweight fingerprint used by [SandeshIndex] to decide between incremental append and full rebuild. */
data class TableStats(val count: Int, val maxId: Long, val unread: Int)

/**
 * Talks to Android's shared SMS database (the "Telephony provider") as the single write source
 * of truth, while delegating inbox/search/finance/upcoming reads to [SandeshIndex] (a local
 * SQLite + FTS4 mirror synced incrementally) for instant performance on large inboxes.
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


    private val mms = MmsStore(context)
    private val overrides get() = SavedOverrides.get(context)
    private val index get() = SandeshIndex.get(context)

    /** Ensures the local index is up to date, then returns all conversations newest first. */
    fun conversations(forceFullSync: Boolean = false): List<Conversation> {
        index.sync(this, forceFull = forceFullSync)
        return index.conversations()
    }

    /** Returns every SMS and MMS in one conversation, sorted oldest first, with batched MMS loading. */
    fun messages(threadId: Long): List<Message> {
        val out = ArrayList<Message>()
        query("${Telephony.Sms.THREAD_ID} = ?", arrayOf(threadId.toString()), "${Telephony.Sms.DATE} ASC") { out += it }
        val mmsRows = mms.rows("${Telephony.Mms.THREAD_ID} = ?", arrayOf(threadId.toString()))
        if (mmsRows.isNotEmpty()) {
            val contents = mms.contentsFor(mmsRows.map { it.id })
            mmsRows.forEach { row -> out += mmsMessage(row, contents[row.id]) }
        }
        return out.sortedBy { it.date }
    }

    /** Bank / UPI / card transactions received between [from] and [to] (milliseconds). */
    fun transactions(from: Long, to: Long): List<FinanceItem> {
        ensureIndexed()
        return index.transactions(from, to)
    }

    /** Every transaction SMS since [from] about [account], newest first. */
    fun accountMessages(account: AccountSummary, from: Long): List<AccountMessage> {
        ensureIndexed()
        return index.accountMessages(account, from)
    }

    /** Every SMS since [from] that names a bank account, card or wallet, newest first. */
    fun accountEvents(from: Long): List<AccountEvent> {
        ensureIndexed()
        return index.accountEvents(from)
    }

    /** Credit card bills from statement SMS since [from], each marked paid if a card payment came later. */
    fun bills(from: Long): List<app.sandesh.core.Bill> {
        ensureIndexed()
        return index.bills(from)
    }

    /** Train and flight bookings and parcels from SMS since [from], folded per booking. */
    fun trips(from: Long, today: java.time.LocalDate): List<app.sandesh.core.UpcomingTrip> {
        ensureIndexed()
        return index.trips(from, today)
    }

    /** Messages (SMS and MMS) containing [text], newest first, via local FTS4 index. */
    fun searchMessages(text: String, limit: Int = 300, cancelled: () -> Boolean = { false }): List<Message> {
        ensureIndexed()
        return index.searchMessages(text, limit, cancelled)
    }

    private fun ensureIndexed() {
        if (!index.isPopulated()) index.sync(this)
    }

    /** The starred messages that still exist, newest first. Keys look like "s123@date" (see [starKey]). */
    fun starredMessages(keys: Set<String>): List<Message> {
        if (keys.isEmpty()) return emptyList()
        val ids = keys.map { it.substringBefore('@') }
        val smsIds = ids.filter { it.startsWith("s") }.mapNotNull { it.drop(1).toLongOrNull() }
        val mmsIds = ids.filter { it.startsWith("m") }.mapNotNull { it.drop(1).toLongOrNull() }
        val out = ArrayList<Message>()
        for (chunk in smsIds.distinct().chunked(400)) {
            query("${Telephony.Sms._ID} IN (${chunk.joinToString(",")})", null, "${Telephony.Sms.DATE} DESC") { out += it }
        }
        if (mmsIds.isNotEmpty()) {
            val rows = mms.rowsByIds(mmsIds)
            val contents = mms.contentsFor(rows.map { it.id })
            rows.forEach { row -> out += mmsMessage(row, contents[row.id]) }
        }
        return out.filter { it.starKey in keys }.sortedByDescending { it.date }
    }

    // --- Helpers for SandeshIndex incremental sync ---

    internal fun smsStats(): TableStats {
        var count = 0
        var maxId = 0L
        resolver.query(Telephony.Sms.CONTENT_URI, arrayOf(Telephony.Sms._ID), null, null, "${Telephony.Sms._ID} DESC")?.use { c ->
            count = c.count
            if (c.moveToFirst()) maxId = c.getLong(0)
        }
        val unread = resolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms._ID),
            "${Telephony.Sms.TYPE} = ? AND ${Telephony.Sms.READ} = 0",
            arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString()),
            null,
        )?.use { it.count } ?: 0
        return TableStats(count, maxId, unread)
    }

    internal fun mmsStats(): TableStats {
        val rows = mms.rows(null, null)
        val maxId = rows.maxOfOrNull { it.id } ?: 0L
        val unread = rows.count { it.box == Telephony.Mms.MESSAGE_BOX_INBOX && !it.read }
        return TableStats(rows.size, maxId, unread)
    }

    internal fun allSms(): List<Message> {
        val out = ArrayList<Message>()
        query(null, null, "${Telephony.Sms.DATE} DESC") { out += it }
        return out
    }

    internal fun smsAfterId(lastId: Long): List<Message> {
        val out = ArrayList<Message>()
        query("${Telephony.Sms._ID} > ?", arrayOf(lastId.toString()), "${Telephony.Sms._ID} ASC") { out += it }
        return out
    }

    internal fun allMms(): List<Message> {
        val rows = mms.rows(null, null)
        if (rows.isEmpty()) return emptyList()
        val contents = mms.contentsFor(rows.map { it.id })
        return rows.map { row -> mmsMessage(row, contents[row.id]) }
    }

    internal fun mmsAfterId(lastId: Long): List<Message> {
        val rows = mms.rows("${Telephony.Mms._ID} > ?", arrayOf(lastId.toString()), ascending = true)
        if (rows.isEmpty()) return emptyList()
        val contents = mms.contentsFor(rows.map { it.id })
        return rows.map { row -> mmsMessage(row, contents[row.id]) }
    }

    /** Builds a [Message] from an MMS row using a pre-fetched (text, attachments) pair when available. */
    private fun mmsMessage(row: MmsStore.Row, prefetched: Pair<String, List<Attachment>>?): Message {
        val (text, attachments) = prefetched ?: mms.content(row.id)
        val type = when (row.box) {
            Telephony.Mms.MESSAGE_BOX_INBOX -> Telephony.Sms.MESSAGE_TYPE_INBOX
            Telephony.Mms.MESSAGE_BOX_OUTBOX -> Telephony.Sms.MESSAGE_TYPE_OUTBOX
            MmsStore.BOX_FAILED -> Telephony.Sms.MESSAGE_TYPE_FAILED
            else -> Telephony.Sms.MESSAGE_TYPE_SENT
        }
        val sender = if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) mms.sender(row.id) else null
        return Message(
            id = row.id, threadId = row.threadId, address = sender.orEmpty(), body = text,
            date = row.date, type = type, status = Telephony.Sms.STATUS_NONE, read = row.read,
            isMms = true, attachments = attachments,
        )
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

    /** Reads the thread id assigned by Android to an inserted SMS URI (avoids re-calling getOrCreateThreadId). */
    fun threadIdOf(smsUri: Uri): Long? = runCatching {
        resolver.query(smsUri, arrayOf(Telephony.Sms.THREAD_ID), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        }
    }.getOrNull()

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
        // Under the index lock: these writes wake the inbox observer, and a sync that ran between
        // the phone's write and the index's would see the unread counts disagree and rebuild the
        // whole index (about 2 s on a phone with 10,000 messages), holding up everything else.
        index.markThreadRead(threadId) {
            // A phone with no MMS support can refuse the MMS write; the texts still get marked read.
            runCatching { mms.markThreadRead(threadId) }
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
    }

    /** Deletes single messages (SMS or MMS) from the phone. */
    fun deleteMessages(messages: Collection<Message>) {
        val smsIds = messages.filterNot { it.isMms }.map { it.id }
        val mmsList = messages.filter { it.isMms }
        for (chunk in smsIds.chunked(400)) {
            val ok = runCatching {
                resolver.delete(Telephony.Sms.CONTENT_URI, "${Telephony.Sms._ID} IN (${chunk.joinToString(",")})", null)
            }.isSuccess
            if (!ok) {
                chunk.forEach { id ->
                    runCatching { resolver.delete(ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id), null, null) }
                }
            }
        }
        mmsList.forEach { m ->
            runCatching { resolver.delete(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, m.id), null, null) }
        }
    }

    /**
     * Removes a failed SMS that is being sent again. False if it's gone or no longer failed: a second
     * tap on "Send again" must not send it twice. Asks by selection, because Android's SMS store
     * ignores the selection when the address names a single message.
     */
    fun deleteFailed(smsId: Long): Boolean = resolver.delete(
        Telephony.Sms.CONTENT_URI,
        "${Telephony.Sms._ID} = ? AND ${Telephony.Sms.TYPE} != ${Telephony.Sms.MESSAGE_TYPE_INBOX} AND (${Telephony.Sms.TYPE} = ? OR ${Telephony.Sms.STATUS} = ?)",
        arrayOf(smsId.toString(), Telephony.Sms.MESSAGE_TYPE_FAILED.toString(), Telephony.Sms.STATUS_FAILED.toString()),
    ) > 0

    /** Deletes received OTP messages older than [before] (milliseconds). Returns how many went. */
    fun deleteOtpsOlderThan(before: Long): Int {
        val old = ArrayList<Message>()
        query(
            "${Telephony.Sms.TYPE} = ? AND ${Telephony.Sms.DATE} < ?",
            arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), before.toString()),
            "${Telephony.Sms.DATE} DESC",
        ) { m ->
            // Only real codes: a sender the user moved into OTPs never loses other messages,
            // and nothing from a phone number (a person) is ever deleted automatically.
            if (overrides.classify(m.address, m.body) == Category.OTP && OtpExtractor.mayAutoDelete(m.address, m.body)) old += m
        }
        deleteMessages(old)
        return old.size
    }

    fun deleteThread(threadId: Long) {
        // Deletes the thread's SMS and MMS together.
        resolver.delete(Uri.withAppendedPath(Telephony.Threads.CONTENT_URI, threadId.toString()), null, null)
    }

    /**
     * Everyone in a thread, joined by ", " for a group, as the inbox shows it. Queries only this
     * thread rather than dumping the entire canonical-addresses table.
     */
    fun addressOf(threadId: Long): String =
        recipientsForThread(context, threadId).filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.joinToString(", ")
            ?: messages(threadId).lastOrNull { it.address.isNotBlank() }?.address.orEmpty()

    /** The SMS a chat has received lately, for [SpamFilter.verdict]. Read from the phone, not the index, which may be behind. */
    fun recentTexts(threadId: Long, now: Long = System.currentTimeMillis()): List<String> {
        val windowStart = now - RecentTexts.WINDOW_MS
        // A photo sent back is a reply too, so only texts after it count.
        val lastMmsReply = mms.rows(
            "${Telephony.Mms.THREAD_ID} = ? AND ${Telephony.Mms.MESSAGE_BOX} != ${Telephony.Mms.MESSAGE_BOX_INBOX} AND ${Telephony.Mms.DATE} >= ?",
            arrayOf(threadId.toString(), (windowStart / 1000).toString()),
            limit = 1,
        ).firstOrNull()?.date ?: 0L
        val rows = ArrayList<Pair<Int, String>>()
        query(
            "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.DATE} >= ?",
            arrayOf(threadId.toString(), maxOf(windowStart, lastMmsReply).toString()),
            "${Telephony.Sms.DATE} DESC",
            limit = RecentTexts.LIMIT,
        ) { rows += it.type to it.body }
        return RecentTexts.sinceLastReply(rows)
    }

    /** Thread for one address, or for a group when [address] lists several ("a, b"). */
    fun threadIdFor(address: String): Long =
        Telephony.Threads.getOrCreateThreadId(context, splitRecipients(address).toSet())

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

/** A LIKE pattern that matches [text] literally: "50%" must not mean "50 then anything". Use with ESCAPE '\'. */
fun likePattern(text: String): String =
    "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

/** "98111 11111, +91 98222 22222" -> two recipients. */
fun splitRecipients(address: String): List<String> =
    address.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }

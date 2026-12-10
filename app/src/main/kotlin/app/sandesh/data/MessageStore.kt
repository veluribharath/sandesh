package app.sandesh.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import app.sandesh.core.AttachmentLabel
import app.sandesh.core.Category
import app.sandesh.core.OtpExtractor
import app.sandesh.core.FinanceParser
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

    private companion object {
        /** Just enough to find each thread's newest message and count unread ones. */
        val LIGHT = arrayOf(Telephony.Sms._ID, Telephony.Sms.THREAD_ID, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ)
    }

    private val mms = MmsStore(context)
    private val overrides = SavedOverrides.get(context)
    private val spam = SpamFilter.get(context)

    /**
     * Newest message of each conversation (SMS or MMS), sorted newest first.
     *
     * Two passes keep this fast on a phone with years of SMS: the first walks the newest
     * [scanLimit] messages reading only small columns (no bodies), to find each thread's newest
     * message and its unread count; the second fetches body and sender for just those newest
     * messages, one row per chat. Reading every body used to move megabytes across processes.
     */
    fun conversations(scanLimit: Int = 8000): List<Conversation> {
        val latestId = HashMap<Long, Long>()     // thread -> newest SMS id
        val latestDate = HashMap<Long, Long>()
        val unread = HashMap<Long, Int>()
        resolver.query(Telephony.Sms.CONTENT_URI, LIGHT, null, null, "${Telephony.Sms.DATE} DESC")?.use { c ->
            var n = 0
            while (n < scanLimit && c.moveToNext()) {
                n++
                val thread = c.getLong(1)
                if (thread !in latestId) { latestId[thread] = c.getLong(0); latestDate[thread] = c.getLong(2) }
                if (c.getInt(3) == Telephony.Sms.MESSAGE_TYPE_INBOX && c.getInt(4) == 0) unread[thread] = (unread[thread] ?: 0) + 1
            }
        }
        val latest = HashMap<Long, Message>(latestId.size * 2)
        latestId.values.chunked(500).forEach { ids ->
            query("${Telephony.Sms._ID} IN (${ids.joinToString(",")})", null, "${Telephony.Sms.DATE} DESC") { m ->
                if (m.threadId !in latest) latest[m.threadId] = m
            }
        }
        // MMS: keep a row only if it's newer than the thread's newest SMS.
        val newerMms = HashMap<Long, MmsStore.Row>()
        mms.rows(null, null, limit = 2000).forEach { row ->
            if (row.box == Telephony.Mms.MESSAGE_BOX_INBOX && !row.read) unread[row.threadId] = (unread[row.threadId] ?: 0) + 1
            val smsDate = latestDate[row.threadId]
            if (row.threadId !in newerMms && (smsDate == null || row.date > smsDate)) newerMms[row.threadId] = row
        }
        newerMms.forEach { (thread, row) ->
            // The MMS may have been deleted since the scan above: fall back to the SMS, or drop the chat.
            val full = runCatching { mmsMessage(row, null) }.getOrNull()
            if (full != null) latest[thread] = full
        }
        val recipients = threadRecipients(context)
        return latest.values.sortedByDescending { it.date }.map { m ->
            val people = recipients[m.threadId]?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }
            val address = people?.joinToString(", ") ?: m.address
            val category = overrides.classify(address, m.body)
            val snippet = m.body.ifBlank { AttachmentLabel.of(m.attachments.map { it.contentType }) }
            Conversation(
                threadId = m.threadId,
                address = address,
                snippet = snippet,
                date = m.date,
                unread = unread[m.threadId] ?: 0,
                // A conversation's tab follows its sender and newest message,
                // unless the user moved this sender to a tab of their choice.
                category = category,
                overridden = overrides.forAddress(address) != null,
                // Detection reads only what the sender wrote; a sender the user reported stays in Spam either way.
                spamReason = spam.verdict(address, m.body, incoming = m.isIncoming)?.reason,
                // Looked up here, off the main thread, so scrolling the inbox never waits on Contacts.
                name = address.split(", ").filter { it.isNotBlank() }.joinToString(", ") { Contacts.displayName(context, it) },
            )
        }
    }

    fun messages(threadId: Long): List<Message> {
        val out = ArrayList<Message>()
        query("${Telephony.Sms.THREAD_ID} = ?", arrayOf(threadId.toString()), "${Telephony.Sms.DATE} ASC") { out += it }
        mms.rows("${Telephony.Mms.THREAD_ID} = ?", arrayOf(threadId.toString())).forEach { out += mmsMessage(it, null) }
        return out.sortedBy { it.date }
    }

    /** Bank / UPI / card transactions received between [from] and [to] (milliseconds). */
    fun transactions(from: Long, to: Long): List<FinanceItem> {
        val out = ArrayList<FinanceItem>()
        query(
            "${Telephony.Sms.TYPE} = ? AND ${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.DATE} < ?",
            arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), from.toString(), to.toString()),
            "${Telephony.Sms.DATE} DESC",
        ) { m ->
            if (overrides.classify(m.address, m.body) == Category.TRANSACTIONS) {
                FinanceParser.parse(m.address, m.body)?.let { out += FinanceItem(it, m.date, m.threadId, m.address) }
            }
        }
        return out
    }

    /** Every transaction SMS since [from] about [account], newest first. */
    fun accountMessages(account: AccountSummary, from: Long): List<AccountMessage> {
        val out = ArrayList<AccountMessage>()
        query(
            "${Telephony.Sms.TYPE} = ? AND ${Telephony.Sms.DATE} >= ?",
            arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), from.toString()),
            "${Telephony.Sms.DATE} DESC",
        ) { m ->
            if (overrides.classify(m.address, m.body) == Category.TRANSACTIONS) {
                val update = app.sandesh.core.AccountParser.parse(m.address, m.body)
                val tx = FinanceParser.parse(m.address, m.body)
                if (account.owns(m.address, m.body, update, tx)) out += AccountMessage(m, tx)
            }
        }
        return out
    }

    /** Every SMS since [from] that names a bank account, card or wallet, newest first. */
    fun accountEvents(from: Long, limit: Int = Int.MAX_VALUE): List<AccountEvent> {
        val out = ArrayList<AccountEvent>()
        query(
            "${Telephony.Sms.TYPE} = ? AND ${Telephony.Sms.DATE} >= ?",
            arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), from.toString()),
            "${Telephony.Sms.DATE} DESC",
            limit,
        ) { m ->
            if (overrides.classify(m.address, m.body) == Category.TRANSACTIONS) {
                app.sandesh.core.AccountParser.parse(m.address, m.body)?.let { out += AccountEvent(it, m.date) }
            }
        }
        return out
    }

    /** Credit card bills from statement SMS since [from], each marked paid if a card payment came later. */
    fun bills(from: Long): List<app.sandesh.core.Bill> {
        val statements = ArrayList<app.sandesh.core.Bills.Statement>()
        val payments = ArrayList<app.sandesh.core.Bills.Payment>()
        val zone = java.time.ZoneId.systemDefault()
        query(
            "${Telephony.Sms.TYPE} = ? AND ${Telephony.Sms.DATE} >= ?",
            arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), from.toString()),
            "${Telephony.Sms.DATE} DESC",
        ) { m ->
            if (overrides.classify(m.address, m.body) == Category.TRANSACTIONS) {
                app.sandesh.core.AccountParser.parse(m.address, m.body)?.let { u ->
                    if (u.dueDate != null && u.totalDue != null) {
                        val day = java.time.Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate()
                        statements += app.sandesh.core.Bills.Statement(u, m.date, day, m.threadId, m.id)
                    }
                }
                FinanceParser.parse(m.address, m.body)?.let { tx ->
                    if (tx.direction == app.sandesh.core.Direction.TRANSFER) payments += app.sandesh.core.Bills.Payment(tx, m.date, m.body)
                }
            }
        }
        return app.sandesh.core.Bills.from(statements, payments)
    }

    /** Train and flight bookings and parcels from SMS since [from], folded per booking. */
    fun trips(from: Long, today: java.time.LocalDate): List<app.sandesh.core.UpcomingTrip> {
        val seen = ArrayList<app.sandesh.core.Upcoming.Sighting>()
        val zone = java.time.ZoneId.systemDefault()
        query(
            "${Telephony.Sms.TYPE} = ? AND ${Telephony.Sms.DATE} >= ?",
            arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), from.toString()),
            "${Telephony.Sms.DATE} DESC",
            5000,
        ) { m ->
            if (overrides.classify(m.address, m.body) == Category.PROMOTIONS) return@query
            val day = java.time.Instant.ofEpochMilli(m.date).atZone(zone).toLocalDate()
            app.sandesh.core.TripParser.parse(m.address, m.body, day)?.let { seen += app.sandesh.core.Upcoming.Sighting(it, m.date, day, m.threadId) }
        }
        return app.sandesh.core.Upcoming.collect(seen, today)
    }

    /** Threads that contain [text] in any SMS or MMS. */
    fun searchThreads(text: String, limit: Int = 1000): Set<Long> {
        val out = HashSet<Long>()
        query("${Telephony.Sms.BODY} LIKE ? ESCAPE '\\'", arrayOf(likePattern(text)), "${Telephony.Sms.DATE} DESC", limit) { out += it.threadId }
        val ids = mms.searchText(text)
        if (ids.isNotEmpty()) {
            mms.rows("${Telephony.Mms._ID} IN (${ids.joinToString(",")})", null).forEach { out += it.threadId }
        }
        return out
    }

    /** Messages (SMS and MMS) containing [text], newest first. */
    fun searchMessages(text: String, limit: Int = 300): List<Message> {
        val out = ArrayList<Message>()
        query("${Telephony.Sms.BODY} LIKE ? ESCAPE '\\'", arrayOf(likePattern(text)), "${Telephony.Sms.DATE} DESC", limit) { out += it }
        val ids = mms.searchText(text)
        if (ids.isNotEmpty()) {
            mms.rows("${Telephony.Mms._ID} IN (${ids.joinToString(",")})", null, limit = 100).forEach { out += mmsMessage(it, null) }
        }
        return out.sortedByDescending { it.date }.take(limit)
    }

    /** The starred messages that still exist, newest first. Keys look like "s123@date" (see [starKey]). */
    fun starredMessages(keys: Set<String>): List<Message> {
        if (keys.isEmpty()) return emptyList()
        val ids = keys.map { it.substringBefore('@') }
        val sms = ids.filter { it.startsWith("s") }.mapNotNull { it.drop(1).toLongOrNull() }
        val mmsIds = ids.filter { it.startsWith("m") }.mapNotNull { it.drop(1).toLongOrNull() }
        val out = ArrayList<Message>()
        if (sms.isNotEmpty()) query("${Telephony.Sms._ID} IN (${sms.joinToString(",")})", null, "${Telephony.Sms.DATE} DESC") { out += it }
        if (mmsIds.isNotEmpty()) mms.rows("${Telephony.Mms._ID} IN (${mmsIds.joinToString(",")})", null).forEach { out += mmsMessage(it, null) }
        return out.filter { it.starKey in keys }.sortedByDescending { it.date }
    }

    /** Builds a [Message] from an MMS row. [bodyOverride] skips loading the parts. */
    private fun mmsMessage(row: MmsStore.Row, bodyOverride: String?): Message {
        val (text, attachments) = if (bodyOverride != null) bodyOverride to emptyList() else mms.content(row.id)
        val type = when (row.box) {
            Telephony.Mms.MESSAGE_BOX_INBOX -> Telephony.Sms.MESSAGE_TYPE_INBOX
            Telephony.Mms.MESSAGE_BOX_OUTBOX -> Telephony.Sms.MESSAGE_TYPE_OUTBOX
            MmsStore.BOX_FAILED -> Telephony.Sms.MESSAGE_TYPE_FAILED
            else -> Telephony.Sms.MESSAGE_TYPE_SENT
        }
        val sender = if (bodyOverride == null && type == Telephony.Sms.MESSAGE_TYPE_INBOX) mms.sender(row.id) else null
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
        mms.markThreadRead(threadId)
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

    /** Deletes single messages (SMS or MMS) from the phone. */
    fun deleteMessages(messages: Collection<Message>) {
        messages.forEach { m ->
            val base = if (m.isMms) Telephony.Mms.CONTENT_URI else Telephony.Sms.CONTENT_URI
            runCatching { resolver.delete(android.content.ContentUris.withAppendedId(base, m.id), null, null) }
        }
    }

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
     * Everyone in a thread, joined by ", " for a group, as the inbox shows it. Falls back to the
     * newest incoming message's sender when Android has no recipient list for the thread.
     */
    fun addressOf(threadId: Long): String =
        threadRecipients(context)[threadId]?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }?.joinToString(", ")
            ?: messages(threadId).lastOrNull { it.address.isNotBlank() }?.address.orEmpty()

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

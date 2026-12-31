package app.sandesh.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.provider.Telephony
import app.sandesh.core.AccountParser
import app.sandesh.core.AttachmentLabel
import app.sandesh.core.Bill
import app.sandesh.core.Bills
import app.sandesh.core.Category
import app.sandesh.core.Direction
import app.sandesh.core.FinanceParser
import app.sandesh.core.NumberSearch
import app.sandesh.core.TripParser
import app.sandesh.core.Upcoming
import app.sandesh.core.UpcomingTrip
import app.sandesh.settings.Feature
import app.sandesh.settings.Prefs
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Local derived SQLite + FTS4 index of Android's TelephonyProvider.
 *
 * Android's SMS/MMS database remains the single write source of truth (so switching back to
 * Google Messages loses nothing). This index mirrors messages locally with precomputed categories
 * and FTS4 full-text search so inbox loads, search across 50,000+ messages, Finance, Accounts,
 * and Upcoming stay instant without repeated full-database rescans or an 8,000-SMS cliff.
 *
 * Excluded from both cloud backup and Android 12+ Device-to-Device transfer.
 */
class SandeshIndex private constructor(private val context: Context) {
    private val lock = Any()
    private val db = Helper(context).writableDatabase
    private val overrides get() = SavedOverrides.get(context)
    private val spam get() = SpamFilter.get(context)

    /**
     * Synchronizes the local index against [store].
     * Uses fast incremental appends when only new SMS/MMS arrived, and a single-transaction
     * rebuild on first launch, parser upgrades, or external deletes/edits.
     */
    fun sync(store: MessageStore, forceFull: Boolean = false) = synchronized(lock) {
        val currentVersion = metaInt(META_PARSER_VERSION)
        val currentPolicy = metaStr(META_POLICY_SIG)
        val desiredPolicy = policySignature()

        if (forceFull || currentVersion != PARSER_VERSION) {
            fullRebuild(store, desiredPolicy)
            return@synchronized
        }

        val (smsCount, smsMaxId, smsUnread) = store.smsStats()
        val (mmsCount, mmsMaxId, mmsUnread) = store.mmsStats()
        val prevSmsCount = metaInt(META_SMS_COUNT)
        val prevSmsMaxId = metaLong(META_SMS_MAX_ID)
        val prevSmsUnread = metaInt(META_SMS_UNREAD)
        val prevMmsCount = metaInt(META_MMS_COUNT)
        val prevMmsMaxId = metaLong(META_MMS_MAX_ID)
        val prevMmsUnread = metaInt(META_MMS_UNREAD)

        if (smsCount == prevSmsCount && smsMaxId == prevSmsMaxId && smsUnread == prevSmsUnread &&
            mmsCount == prevMmsCount && mmsMaxId == prevMmsMaxId && mmsUnread == prevMmsUnread
        ) {
            if (currentPolicy != desiredPolicy) {
                reclassifyLocked(desiredPolicy)
            }
            return@synchronized
        }

        // Incremental path: only new rows appended at the end (no deletions or external read-state edits).
        val canIncrementSms = smsCount >= prevSmsCount && smsMaxId >= prevSmsMaxId
        val canIncrementMms = mmsCount >= prevMmsCount && mmsMaxId >= prevMmsMaxId
        if (canIncrementSms && canIncrementMms && (prevSmsCount > 0 || prevMmsCount > 0)) {
            val newSms = if (smsMaxId > prevSmsMaxId) store.smsAfterId(prevSmsMaxId) else emptyList()
            val newMms = if (mmsMaxId > prevMmsMaxId) store.mmsAfterId(prevMmsMaxId) else emptyList()
            val expectedSmsUnread = prevSmsUnread + newSms.count { it.isIncoming && !it.read }
            val expectedMmsUnread = prevMmsUnread + newMms.count { it.isIncoming && !it.read }
            if (prevSmsCount + newSms.size == smsCount &&
                prevMmsCount + newMms.size == mmsCount &&
                expectedSmsUnread == smsUnread &&
                expectedMmsUnread == mmsUnread
            ) {
                applyIncrementalLocked(store, newSms, newMms, smsCount, smsMaxId, smsUnread, mmsCount, mmsMaxId, mmsUnread, desiredPolicy)
                if (currentPolicy != desiredPolicy) reclassifyLocked(desiredPolicy)
                return@synchronized
            }
        }

        fullRebuild(store, desiredPolicy)
    }

    /** Recomputes thread categories and spam flags purely inside local SQLite (no Telephony scan). */
    fun reclassify() = synchronized(lock) {
        reclassifyLocked(policySignature())
    }

    /**
     * Runs [writePhone] (marking the thread read in Android's SMS store), then the same change
     * here, with no sync in between: a sync then finds the unread counts agree and has nothing
     * to do. If [writePhone] fails the index is left alone, and the next sync notices.
     */
    fun markThreadRead(threadId: Long, writePhone: () -> Unit) = synchronized(lock) {
        writePhone()
        runCatching { markThreadReadLocal(threadId) }
        Unit
    }

    /** The index half of [markThreadRead]; callers go through that so the two writes stay together. */
    private fun markThreadReadLocal(threadId: Long) {
        db.beginTransaction()
        try {
            val clearedSms = db.update("messages", ContentValues().apply { put("read", 1) }, "thread_id = ? AND is_mms = 0 AND type = ? AND read = 0", arrayOf(threadId.toString(), Telephony.Sms.MESSAGE_TYPE_INBOX.toString()))
            val clearedMms = db.update("messages", ContentValues().apply { put("read", 1) }, "thread_id = ? AND is_mms = 1 AND type = ? AND read = 0", arrayOf(threadId.toString(), Telephony.Sms.MESSAGE_TYPE_INBOX.toString()))
            db.update("threads", ContentValues().apply { put("unread", 0) }, "thread_id = ?", arrayOf(threadId.toString()))
            if (clearedSms > 0) putMeta(META_SMS_UNREAD, (metaInt(META_SMS_UNREAD) - clearedSms).coerceAtLeast(0).toString())
            if (clearedMms > 0) putMeta(META_MMS_UNREAD, (metaInt(META_MMS_UNREAD) - clearedMms).coerceAtLeast(0).toString())
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Returns all conversations sorted newest first directly from the local `threads` table. */
    fun conversations(): List<Conversation> = synchronized(lock) {
        val out = ArrayList<Conversation>()
        db.rawQuery(
            "SELECT thread_id, address, snippet, date, unread, category, overridden, spam_reason FROM threads ORDER BY date DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val cat = Category.entries.firstOrNull { it.name == c.getString(5) } ?: Category.PERSONAL
                out += Conversation(
                    threadId = c.getLong(0),
                    address = c.getString(1).orEmpty(),
                    snippet = c.getString(2).orEmpty(),
                    date = c.getLong(3),
                    unread = c.getInt(4),
                    category = cat,
                    overridden = c.getInt(6) == 1,
                    spamReason = if (c.isNull(7)) null else c.getString(7),
                    // Looked up here, off the main thread, so scrolling the inbox never waits on Contacts.
                    name = c.getString(1).orEmpty().split(", ").filter { it.isNotBlank() }
                        .joinToString(", ") { Contacts.displayName(context, it) },
                )
            }
        }
        out
    }

    /**
     * Instant full-text search using FTS4 with LIKE fallback for punctuation/currency queries.
     * Amounts are found however they are grouped: 45000 finds 45,000 and the other way round.
     * An amount search may read many messages; it stops early once [cancelled], as when the user types on.
     */
    fun searchMessages(query: String, limit: Int = 300, cancelled: () -> Boolean = { false }): List<Message> = synchronized(lock) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@synchronized emptyList()

        val (amounts, words) = NumberSearch.split(trimmed)
        val ftsQuery = buildFtsQuery(words)
        // FTS drops symbols ("₹500" would match any "500", "a/c" any "a" and "c"), so a query with
        // symbols is matched literally instead, as Sandesh always did.
        val hasSymbols = words.any { !it.isLetterOrDigit() && !it.isWhitespace() }
        val keys = LinkedHashSet<String>()
        if ((ftsQuery != null || amounts.isNotEmpty()) && !hasSymbols) {
            // One MATCH for the words and one per amount: OR and AND in a single MATCH group
            // differently depending on how SQLite was built.
            val matches = listOfNotNull(ftsQuery) + amounts.map { it.ftsCandidates() }
            val more = " AND f.docid IN (SELECT docid FROM messages_fts WHERE messages_fts MATCH ?)".repeat(matches.size - 1)
            runCatching {
                db.rawQuery(
                    """
                    SELECT m.msg_key
                    FROM messages_fts f
                    JOIN messages m ON m.msg_key = f.msg_key
                    WHERE f.messages_fts MATCH ?$more
                    ORDER BY m.date DESC
                    """.trimIndent() + if (amounts.isEmpty()) " LIMIT $limit" else "",
                    matches.toTypedArray(),
                ).use { c ->
                    if (amounts.isEmpty()) {
                        while (c.moveToNext()) keys += c.getString(0)
                    } else {
                        // The index can't tell 45,000 from 1,45,000, so look at the texts.
                        return@synchronized pagedLocked(c, limit, cancelled) { m -> amounts.all { it.isIn(m.body) || it.isIn(m.address) } }
                    }
                }
            }
        } else {
            val likes = NumberSearch.spellings(trimmed).map(::likePattern)
            val where = likes.joinToString(" OR ") { "body LIKE ? ESCAPE '\\' OR address LIKE ? ESCAPE '\\'" }
            db.rawQuery(
                "SELECT msg_key FROM messages WHERE $where ORDER BY date DESC" + if (amounts.isEmpty()) " LIMIT $limit" else "",
                likes.flatMap { listOf(it, it) }.toTypedArray(),
            ).use { c ->
                // LIKE finds 45,000.00 inside 1,45,000.00 too.
                if (amounts.isNotEmpty()) return@synchronized pagedLocked(c, limit, cancelled) { m ->
                    NumberSearch.hasAsTyped(m.body, trimmed) || NumberSearch.hasAsTyped(m.address, trimmed)
                }
                while (c.moveToNext()) keys += c.getString(0)
            }
        }

        if (keys.isEmpty()) return@synchronized emptyList()
        loadMessagesByKeysLocked(keys)
    }

    /** Bank / UPI / card transactions received between [from] and [to] (milliseconds). */
    fun transactions(from: Long, to: Long): List<FinanceItem> = synchronized(lock) {
        val out = ArrayList<FinanceItem>()
        db.rawQuery(
            """
            SELECT thread_id, address, body, date
            FROM messages
            WHERE is_mms = 0 AND type = ? AND category = ? AND date >= ? AND date < ?
            ORDER BY date DESC
            """.trimIndent(),
            arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), Category.TRANSACTIONS.name, from.toString(), to.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val threadId = c.getLong(0)
                val address = c.getString(1).orEmpty()
                val body = c.getString(2).orEmpty()
                val date = c.getLong(3)
                FinanceParser.parse(address, body)?.let { out += FinanceItem(it, date, threadId, address) }
            }
        }
        out
    }

    /** Every SMS since [from] that names a bank account, card or wallet, newest first. */
    fun accountEvents(from: Long): List<AccountEvent> = synchronized(lock) {
        val out = ArrayList<AccountEvent>()
        db.rawQuery(
            """
            SELECT address, body, date
            FROM messages
            WHERE is_mms = 0 AND type = ? AND category = ? AND date >= ?
            ORDER BY date DESC
            """.trimIndent(),
            arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), Category.TRANSACTIONS.name, from.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val address = c.getString(0).orEmpty()
                val body = c.getString(1).orEmpty()
                val date = c.getLong(2)
                AccountParser.parse(address, body)?.let { out += AccountEvent(it, date) }
            }
        }
        out
    }

    /** Every transaction SMS since [from] about [account], newest first. */
    fun accountMessages(account: AccountSummary, from: Long): List<AccountMessage> = synchronized(lock) {
        val out = ArrayList<AccountMessage>()
        db.rawQuery(
            """
            SELECT id, thread_id, address, body, date, type, status, read
            FROM messages
            WHERE is_mms = 0 AND type = ? AND category = ? AND date >= ?
            ORDER BY date DESC
            """.trimIndent(),
            arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), Category.TRANSACTIONS.name, from.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val m = Message(
                    id = c.getLong(0),
                    threadId = c.getLong(1),
                    address = c.getString(2).orEmpty(),
                    body = c.getString(3).orEmpty(),
                    date = c.getLong(4),
                    type = c.getInt(5),
                    status = c.getInt(6),
                    read = c.getInt(7) == 1,
                )
                val update = AccountParser.parse(m.address, m.body)
                val tx = FinanceParser.parse(m.address, m.body)
                if (account.owns(m.address, m.body, update, tx)) out += AccountMessage(m, tx)
            }
        }
        out
    }

    /** Credit card bills from statement SMS since [from], marked paid if a card payment came later. */
    fun bills(from: Long): List<Bill> = synchronized(lock) {
        val statements = ArrayList<Bills.Statement>()
        val payments = ArrayList<Bills.Payment>()
        val zone = ZoneId.systemDefault()
        db.rawQuery(
            """
            SELECT id, thread_id, address, body, date
            FROM messages
            WHERE is_mms = 0 AND type = ? AND category = ? AND date >= ?
            ORDER BY date DESC
            """.trimIndent(),
            arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), Category.TRANSACTIONS.name, from.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val threadId = c.getLong(1)
                val address = c.getString(2).orEmpty()
                val body = c.getString(3).orEmpty()
                val date = c.getLong(4)
                AccountParser.parse(address, body)?.let { u ->
                    if (u.dueDate != null && u.totalDue != null) {
                        val day = Instant.ofEpochMilli(date).atZone(zone).toLocalDate()
                        statements += Bills.Statement(u, date, day, threadId, id)
                    }
                }
                FinanceParser.parse(address, body)?.let { tx ->
                    if (tx.direction == Direction.TRANSFER) payments += Bills.Payment(tx, date, body)
                }
            }
        }
        Bills.from(statements, payments)
    }

    /** Train and flight bookings and parcels from SMS since [from], folded per booking. */
    fun trips(from: Long, today: LocalDate): List<UpcomingTrip> = synchronized(lock) {
        val seen = ArrayList<Upcoming.Sighting>()
        val zone = ZoneId.systemDefault()
        db.rawQuery(
            """
            SELECT thread_id, address, body, date
            FROM messages
            WHERE is_mms = 0 AND type = ? AND category != ? AND date >= ?
            ORDER BY date DESC
            """.trimIndent(),
            arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), Category.PROMOTIONS.name, from.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val threadId = c.getLong(0)
                val address = c.getString(1).orEmpty()
                val body = c.getString(2).orEmpty()
                val date = c.getLong(3)
                val day = Instant.ofEpochMilli(date).atZone(zone).toLocalDate()
                TripParser.parse(address, body, day)?.let { seen += Upcoming.Sighting(it, date, day, threadId) }
            }
        }
        Upcoming.collect(seen, today)
    }

    fun isPopulated(): Boolean = synchronized(lock) { metaInt(META_PARSER_VERSION) == PARSER_VERSION }

    /** How many full rebuilds this index has done; tests use it to check a sync took the cheap path. */
    internal var fullRebuilds = 0
        private set

    private fun fullRebuild(store: MessageStore, policySig: String) {
        fullRebuilds++
        val recipients = threadRecipients(context)
        val allSms = store.allSms()
        val allMms = store.allMms()
        val ov = overrides
        val sp = spam

        var smsMaxId = 0L
        var mmsMaxId = 0L
        val latestByThread = HashMap<Long, Message>()
        val unreadByThread = HashMap<Long, Int>()

        db.beginTransaction()
        try {
            db.delete("messages_fts", null, null)
            db.delete("messages", null, null)
            db.delete("threads", null, null)

            val insertMsg = db.compileStatement(
                "INSERT OR REPLACE INTO messages(msg_key, id, is_mms, thread_id, address, body, date, type, status, read, att_label, category) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            )
            val insertFts = db.compileStatement(
                "INSERT INTO messages_fts(msg_key, address, body) VALUES (?, ?, ?)",
            )

            fun writeRow(m: Message) {
                val chatAddr = recipients[m.threadId]?.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: m.address
                val cat = ov.classify(chatAddr, m.body)
                insertMsg.bindString(1, m.key)
                insertMsg.bindLong(2, m.id)
                insertMsg.bindLong(3, if (m.isMms) 1L else 0L)
                insertMsg.bindLong(4, m.threadId)
                insertMsg.bindString(5, m.address)
                insertMsg.bindString(6, m.body)
                insertMsg.bindLong(7, m.date)
                insertMsg.bindLong(8, m.type.toLong())
                insertMsg.bindLong(9, m.status.toLong())
                insertMsg.bindLong(10, if (m.read) 1L else 0L)
                insertMsg.bindString(11, attachmentLabel(m))
                insertMsg.bindString(12, cat.name)
                insertMsg.executeInsert()

                if (m.body.isNotBlank() || chatAddr.isNotBlank()) {
                    insertFts.bindString(1, m.key)
                    insertFts.bindString(2, chatAddr)
                    insertFts.bindString(3, m.body)
                    insertFts.executeInsert()
                }

                val cur = latestByThread[m.threadId]
                if (cur == null || m.date > cur.date) latestByThread[m.threadId] = m
                if (m.isIncoming && !m.read) unreadByThread[m.threadId] = (unreadByThread[m.threadId] ?: 0) + 1
            }

            allSms.forEach { m ->
                if (m.id > smsMaxId) smsMaxId = m.id
                writeRow(m)
            }
            allMms.forEach { m ->
                if (m.id > mmsMaxId) mmsMaxId = m.id
                writeRow(m)
            }

            val insertThread = db.compileStatement(
                "INSERT OR REPLACE INTO threads(thread_id, address, snippet, date, unread, category, overridden, spam_reason, latest_key, latest_incoming) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            )
            latestByThread.values.forEach { m ->
                val address = recipients[m.threadId]?.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: m.address
                val snippet = m.body.ifBlank { attachmentLabel(m) }
                val cat = ov.classify(address, m.body)
                val overridden = ov.forAddress(address) != null
                val reason = sp.verdict(address, m.body, incoming = m.isIncoming) { recentTextsLocked(m.threadId, m.date) }?.reason
                insertThread.bindLong(1, m.threadId)
                insertThread.bindString(2, address)
                insertThread.bindString(3, snippet)
                insertThread.bindLong(4, m.date)
                insertThread.bindLong(5, (unreadByThread[m.threadId] ?: 0).toLong())
                insertThread.bindString(6, cat.name)
                insertThread.bindLong(7, if (overridden) 1L else 0L)
                if (reason == null) insertThread.bindNull(8) else insertThread.bindString(8, reason)
                insertThread.bindString(9, m.key)
                insertThread.bindLong(10, if (m.isIncoming) 1L else 0L)
                insertThread.executeInsert()
            }

            putMeta(META_PARSER_VERSION, PARSER_VERSION.toString())
            putMeta(META_SMS_COUNT, allSms.size.toString())
            putMeta(META_SMS_MAX_ID, smsMaxId.toString())
            putMeta(META_SMS_UNREAD, allSms.count { it.isIncoming && !it.read }.toString())
            putMeta(META_MMS_COUNT, allMms.size.toString())
            putMeta(META_MMS_MAX_ID, mmsMaxId.toString())
            putMeta(META_MMS_UNREAD, allMms.count { it.isIncoming && !it.read }.toString())
            putMeta(META_POLICY_SIG, policySig)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        FinanceCache.invalidate() // Finance reads from here: drop what it worked out from the old rows
    }

    private fun applyIncrementalLocked(
        store: MessageStore,
        newSms: List<Message>,
        newMms: List<Message>,
        smsCount: Int,
        smsMaxId: Long,
        smsUnread: Int,
        mmsCount: Int,
        mmsMaxId: Long,
        mmsUnread: Int,
        policySig: String,
    ) {
        val ov = overrides
        val sp = spam
        val affectedThreads = HashSet<Long>()
        val combined = newSms + newMms
        val threadAddrCache = HashMap<Long, String>()

        fun chatAddressFor(threadId: Long, fallback: String): String =
            threadAddrCache.getOrPut(threadId) {
                recipientsForThread(context, threadId).takeIf { it.isNotEmpty() }?.joinToString(", ") ?: fallback
            }

        db.beginTransaction()
        try {
            combined.forEach { m ->
                val chatAddr = chatAddressFor(m.threadId, m.address)
                val cat = ov.classify(chatAddr, m.body)
                db.insertWithOnConflict(
                    "messages",
                    null,
                    ContentValues().apply {
                        put("msg_key", m.key)
                        put("id", m.id)
                        put("is_mms", if (m.isMms) 1 else 0)
                        put("thread_id", m.threadId)
                        put("address", m.address)
                        put("body", m.body)
                        put("date", m.date)
                        put("type", m.type)
                        put("status", m.status)
                        put("read", if (m.read) 1 else 0)
                        put("att_label", attachmentLabel(m))
                        put("category", cat.name)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
                db.delete("messages_fts", "msg_key = ?", arrayOf(m.key))
                if (m.body.isNotBlank() || chatAddr.isNotBlank()) {
                    db.insert("messages_fts", null, ContentValues().apply {
                        put("msg_key", m.key)
                        put("address", chatAddr)
                        put("body", m.body)
                    })
                }
                affectedThreads += m.threadId
            }

            affectedThreads.forEach { tid ->
                val unread = db.rawQuery(
                    "SELECT COUNT(*) FROM messages WHERE thread_id = ? AND type = ? AND read = 0",
                    arrayOf(tid.toString(), Telephony.Sms.MESSAGE_TYPE_INBOX.toString()),
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

                db.rawQuery(
                    "SELECT msg_key, address, body, date, type, att_label FROM messages WHERE thread_id = ? ORDER BY date DESC LIMIT 1",
                    arrayOf(tid.toString()),
                ).use { c ->
                    if (c.moveToFirst()) {
                        val key = c.getString(0)
                        val fallback = c.getString(1).orEmpty()
                        val body = c.getString(2).orEmpty()
                        val date = c.getLong(3)
                        val incoming = c.getInt(4) == Telephony.Sms.MESSAGE_TYPE_INBOX
                        val attLabel = c.getString(5).orEmpty()
                        val address = chatAddressFor(tid, fallback)
                        val snippet = body.ifBlank { attLabel }
                        val cat = ov.classify(address, body)
                        val overridden = ov.forAddress(address) != null
                        val reason = sp.verdict(address, body, incoming = incoming) { recentTextsLocked(tid, date) }?.reason
                        db.insertWithOnConflict(
                            "threads",
                            null,
                            ContentValues().apply {
                                put("thread_id", tid)
                                put("address", address)
                                put("snippet", snippet)
                                put("date", date)
                                put("unread", unread)
                                put("category", cat.name)
                                put("overridden", if (overridden) 1 else 0)
                                if (reason == null) putNull("spam_reason") else put("spam_reason", reason)
                                put("latest_key", key)
                                put("latest_incoming", if (incoming) 1 else 0)
                            },
                            SQLiteDatabase.CONFLICT_REPLACE,
                        )
                    }
                }
            }

            putMeta(META_SMS_COUNT, smsCount.toString())
            putMeta(META_SMS_MAX_ID, smsMaxId.toString())
            putMeta(META_SMS_UNREAD, smsUnread.toString())
            putMeta(META_MMS_COUNT, mmsCount.toString())
            putMeta(META_MMS_MAX_ID, mmsMaxId.toString())
            putMeta(META_MMS_UNREAD, mmsUnread.toString())
            putMeta(META_POLICY_SIG, policySig)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        FinanceCache.invalidate() // Finance reads from here: drop what it worked out from the old rows
    }

    private fun reclassifyLocked(policySig: String) {
        val ov = overrides
        val sp = spam
        db.beginTransaction()
        try {
            val threadUpdates = ArrayList<ContentValues>()
            val threadIds = ArrayList<Long>()
            val threadAddresses = HashMap<Long, String>()

            db.rawQuery(
                "SELECT t.thread_id, t.address, m.body, t.latest_incoming, t.date FROM threads t LEFT JOIN messages m ON m.msg_key = t.latest_key",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    val tid = c.getLong(0)
                    val address = c.getString(1).orEmpty()
                    val body = c.getString(2).orEmpty()
                    val incoming = c.getInt(3) == 1
                    threadAddresses[tid] = address
                    val cat = ov.classify(address, body)
                    val overridden = ov.forAddress(address) != null
                    val reason = sp.verdict(address, body, incoming = incoming) { recentTextsLocked(tid, c.getLong(4)) }?.reason
                    threadIds += tid
                    threadUpdates += ContentValues().apply {
                        put("category", cat.name)
                        put("overridden", if (overridden) 1 else 0)
                        if (reason == null) putNull("spam_reason") else put("spam_reason", reason)
                    }
                }
            }
            threadIds.forEachIndexed { idx, tid ->
                db.update("threads", threadUpdates[idx], "thread_id = ?", arrayOf(tid.toString()))
            }

            // Recompute per-message categories so Finance/Bills/Upcoming immediately reflect user overrides.
            val msgUpdates = ArrayList<Pair<String, String>>()
            db.rawQuery("SELECT msg_key, thread_id, address, body, category FROM messages", null).use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(0)
                    val tid = c.getLong(1)
                    val addr = threadAddresses[tid] ?: c.getString(2).orEmpty()
                    val body = c.getString(3).orEmpty()
                    val oldCat = c.getString(4)
                    val newCat = ov.classify(addr, body).name
                    if (newCat != oldCat) msgUpdates += key to newCat
                }
            }
            val stmt = db.compileStatement("UPDATE messages SET category = ? WHERE msg_key = ?")
            msgUpdates.forEach { (key, cat) ->
                stmt.bindString(1, cat)
                stmt.bindString(2, key)
                stmt.executeUpdateDelete()
            }

            putMeta(META_POLICY_SIG, policySig)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        FinanceCache.invalidate() // Finance reads from here: drop what it worked out from the old rows
    }

    /** Like [MessageStore.recentTexts], from the index: SMS received in the days before [latest], since any reply. */
    private fun recentTextsLocked(threadId: Long, latest: Long): List<String> {
        val rows = ArrayList<Pair<Int, String>>()
        db.rawQuery(
            "SELECT type, body FROM messages WHERE thread_id = ? AND date >= ? AND (is_mms = 0 OR type != ${Telephony.Sms.MESSAGE_TYPE_INBOX}) ORDER BY date DESC LIMIT ${RecentTexts.LIMIT}",
            arrayOf(threadId.toString(), (latest - RecentTexts.WINDOW_MS).toString()),
        ).use { c -> while (c.moveToNext()) rows += c.getInt(0) to c.getString(1).orEmpty() }
        return RecentTexts.sinceLastReply(rows)
    }

    /** "Photo", "2 photos", "Voice message"... for a message with no text. */
    private fun attachmentLabel(m: Message): String =
        if (m.attachments.isEmpty()) "" else AttachmentLabel.of(m.attachments.map { it.contentType })

    /** The first [limit] messages of [c]'s keys that are [wanted], a page at a time: there can be thousands to look at. */
    private fun pagedLocked(c: Cursor, limit: Int, cancelled: () -> Boolean, wanted: (Message) -> Boolean): List<Message> {
        val hits = ArrayList<Message>()
        while (hits.size < limit && !cancelled()) {
            val page = ArrayList<String>(PAGE)
            while (page.size < PAGE && c.moveToNext()) page += c.getString(0)
            if (page.isEmpty()) break
            hits += loadMessagesByKeysLocked(page).filter(wanted)
        }
        return hits.take(limit)
    }

    private fun loadMessagesByKeysLocked(keys: Collection<String>): List<Message> {
        val out = ArrayList<Message>(keys.size)
        for (chunk in keys.chunked(400)) {
            val placeholders = chunk.joinToString(",") { "?" }
            db.rawQuery(
                "SELECT id, is_mms, thread_id, address, body, date, type, status, read FROM messages WHERE msg_key IN ($placeholders)",
                chunk.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    out += Message(
                        id = c.getLong(0),
                        isMms = c.getInt(1) == 1,
                        threadId = c.getLong(2),
                        address = c.getString(3).orEmpty(),
                        body = c.getString(4).orEmpty(),
                        date = c.getLong(5),
                        type = c.getInt(6),
                        status = c.getInt(7),
                        read = c.getInt(8) == 1,
                    )
                }
            }
        }
        return out.sortedByDescending { it.date }
    }

    private fun policySignature(): String {
        val prefs = Prefs.get(context)
        return "${prefs.isOn(Feature.SPAM)}|${prefs.hideSpam}|${SavedOverrides.revision}|${spam.revision}"
    }

    private fun metaStr(key: String): String? =
        db.rawQuery("SELECT v FROM meta WHERE k = ?", arrayOf(key)).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    private fun metaInt(key: String): Int = metaStr(key)?.toIntOrNull() ?: 0
    private fun metaLong(key: String): Long = metaStr(key)?.toLongOrNull() ?: 0L

    private fun putMeta(key: String, value: String) {
        db.insertWithOnConflict("meta", null, ContentValues().apply { put("k", key); put("v", value) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, "sandesh_index.db", null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE meta (k TEXT PRIMARY KEY, v TEXT NOT NULL)")
            db.execSQL(
                """
                CREATE TABLE messages (
                  msg_key TEXT PRIMARY KEY,
                  id INTEGER NOT NULL,
                  is_mms INTEGER NOT NULL,
                  thread_id INTEGER NOT NULL,
                  address TEXT NOT NULL,
                  body TEXT NOT NULL,
                  date INTEGER NOT NULL,
                  type INTEGER NOT NULL,
                  status INTEGER NOT NULL,
                  read INTEGER NOT NULL,
                  att_label TEXT NOT NULL,
                  category TEXT NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX idx_messages_thread_date ON messages(thread_id, date)")
            db.execSQL("CREATE INDEX idx_messages_finance ON messages(is_mms, type, category, date)")
            db.execSQL("CREATE INDEX idx_messages_date ON messages(date)")
            db.execSQL("CREATE VIRTUAL TABLE messages_fts USING fts4(msg_key, address, body, tokenize=unicode61)")
            db.execSQL(
                """
                CREATE TABLE threads (
                  thread_id INTEGER PRIMARY KEY,
                  address TEXT NOT NULL,
                  snippet TEXT NOT NULL,
                  date INTEGER NOT NULL,
                  unread INTEGER NOT NULL,
                  category TEXT NOT NULL,
                  overridden INTEGER NOT NULL,
                  spam_reason TEXT,
                  latest_key TEXT NOT NULL,
                  latest_incoming INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX idx_threads_date ON threads(date)")
        }

        // The index is only a copy of the phone's SMS database: rebuild it rather than migrate.
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = recreate(db)
        override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = recreate(db)

        private fun recreate(db: SQLiteDatabase) {
            listOf("messages_fts", "messages", "threads", "meta").forEach { db.execSQL("DROP TABLE IF EXISTS $it") }
            onCreate(db)
        }
    }

    companion object {
        /** Bump whenever core parsing/classification rules change so existing phones auto-reindex. */
        // 4: RCS business chats behind Google Messages' @bot.rcs.google.com addresses (0.12.1).
        const val PARSER_VERSION = 5

        /** Candidate messages an amount search reads at a time. */
        private const val PAGE = 400

        private const val META_PARSER_VERSION = "parser_version"
        private const val META_SMS_COUNT = "sms_count"
        private const val META_SMS_MAX_ID = "sms_max_id"
        private const val META_SMS_UNREAD = "sms_unread"
        private const val META_MMS_COUNT = "mms_count"
        private const val META_MMS_MAX_ID = "mms_max_id"
        private const val META_MMS_UNREAD = "mms_unread"
        private const val META_POLICY_SIG = "policy_sig"

        @Volatile private var instance: SandeshIndex? = null

        fun get(context: Context): SandeshIndex = instance ?: synchronized(this) {
            instance ?: SandeshIndex(context.applicationContext).also { instance = it }
        }

        internal fun resetForTests() { instance = null }

        /** Converts user input into a safe FTS4 prefix query (returns null if no searchable word tokens). */
        internal fun buildFtsQuery(raw: String): String? {
            val tokens = raw.split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return null
            return tokens.joinToString(" ") { "$it*" }
        }
    }
}

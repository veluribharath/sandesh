package app.sandesh.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.Telephony
import app.sandesh.core.Category
import java.io.File
import java.util.UUID

/** One delete (a chat, or some messages of a chat) waiting in Recently deleted. */
data class DeletedChat(
    val batch: Long,
    /** Everyone in the chat, joined by ", " for a group, as the inbox showed it. */
    val address: String,
    val snippet: String,
    val messages: Int,
    val deletedAt: Long,
    val category: Category,
) {
    /** Days left before it goes for good, counting a part day as a day: 30 on the day it was deleted. */
    fun daysLeft(now: Long = System.currentTimeMillis()): Int =
        ((deletedAt + RecentlyDeleted.KEEP_MILLIS - now + RecentlyDeleted.DAY - 1) / RecentlyDeleted.DAY).toInt().coerceAtLeast(0)
}

/**
 * Sandesh's recycle bin. Android's SMS database has none, so before a delete Sandesh copies
 * the messages into its own private database (and MMS photos into its own private folder),
 * on this phone only, and removes them from the SMS database. Restore writes them back with
 * their original sender, time and read state; after 30 days they're removed for good.
 *
 * All mutations are serialized so concurrent Restore / Undo / 30-day purge calls never duplicate
 * messages or delete attachment files mid-restore.
 */
class RecentlyDeleted private constructor(private val context: Context) {
    private val lock = Any()
    private val db = Helper(context).writableDatabase
    private val resolver get() = context.contentResolver
    private val files = File(context.noBackupFilesDir, "recently_deleted").apply { mkdirs() }

    /**
     * Moves whole chats here. Only the messages that were copied are removed, so a message
     * that arrives meanwhile stays in the chat. Returns the new batch ids, to undo with [restore].
     */
    fun moveThreads(store: MessageStore, threadIds: Collection<Long>): List<Long> =
        threadIds.mapNotNull { id -> moveMessages(store, store.messages(id), store.addressOf(id)) }

    /**
     * Copies [messages] (all from one chat, [chatAddress]) here, then deletes them from the
     * SMS database. If the copy fails nothing is deleted and the error is thrown.
     */
    fun moveMessages(store: MessageStore, messages: Collection<Message>, chatAddress: String): Long? = synchronized(lock) {
        if (messages.isEmpty()) return null
        val stars = Starred.get(context)
        val now = System.currentTimeMillis()
        val written = ArrayList<File>()
        var copiedCount = 0
        val batch: Long
        db.beginTransaction()
        try {
            batch = db.insertOrThrow("batches", null, ContentValues().apply {
                put("deleted_at", now)
                put("chat", chatAddress)
            })
            messages.forEach { m ->
                val starred = stars.isStarred(m)
                val ok = if (m.isMms) copyMms(batch, m, chatAddress, starred, written) else { copySms(batch, m, starred); true }
                if (ok) copiedCount++
            }
            if (copiedCount > 0) db.setTransactionSuccessful()
        } catch (e: Exception) {
            written.forEach { it.delete() }
            throw e
        } finally {
            db.endTransaction()
        }
        if (copiedCount == 0) {
            written.forEach { it.delete() }
            return null
        }
        store.deleteMessages(messages)
        batch
    }

    private fun copySms(batch: Long, m: Message, starred: Boolean) {
        val values = ContentValues().apply {
            put("batch", batch)
            put("kind", KIND_SMS)
            put("address", m.address)
            put("body", m.body)
            put("date", m.date)
            put("type", m.type)
            put("status", m.status)
            put("read", if (m.read) 1 else 0)
            put("starred", if (starred) 1 else 0)
        }
        // The columns Message doesn't carry.
        resolver.query(
            Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, m.id.toString()),
            arrayOf(Telephony.Sms.DATE_SENT, Telephony.Sms.SUBSCRIPTION_ID, Telephony.Sms.SERVICE_CENTER),
            null, null, null,
        )?.use { c ->
            if (c.moveToFirst()) {
                values.put("date_sent", c.getLong(0))
                if (!c.isNull(1)) values.put("sub_id", c.getInt(1))
                values.put("service_center", c.getString(2))
            }
        }
        db.insertOrThrow("items", null, values)
    }

    private fun copyMms(batch: Long, m: Message, chatAddress: String, starred: Boolean, written: MutableList<File>): Boolean {
        val values = ContentValues().apply {
            put("batch", batch)
            put("kind", KIND_MMS)
            put("body", m.body)
            put("date", m.date)
            put("type", m.type)
            put("read", if (m.read) 1 else 0)
            put("starred", if (starred) 1 else 0)
            put("participants", chatAddress)
        }
        resolver.query(
            Uri.withAppendedPath(Telephony.Mms.CONTENT_URI, m.id.toString()),
            arrayOf(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.DATE_SENT, Telephony.Mms.SUBSCRIPTION_ID, Telephony.Mms.SUBJECT),
            null, null, null,
        )?.use { c ->
            if (!c.moveToFirst()) return false // gone already
            values.put("mms_box", c.getInt(0))
            values.put("date_sent", c.getLong(1))
            if (!c.isNull(2)) values.put("sub_id", c.getInt(2))
            values.put("subject", c.getString(3))
        } ?: return false
        val from = ArrayList<String>()
        val to = ArrayList<String>()
        resolver.query(
            Uri.parse("content://mms/${m.id}/addr"),
            arrayOf(Telephony.Mms.Addr.ADDRESS, Telephony.Mms.Addr.TYPE), null, null, null,
        )?.use { c ->
            while (c.moveToNext()) when (c.getInt(1)) {
                ADDR_FROM -> from += c.getString(0).orEmpty()
                ADDR_TO, ADDR_CC -> to += c.getString(0).orEmpty()
            }
        }
        values.put("address", from.firstOrNull().orEmpty())
        values.put("mms_to", to.joinToString("\n"))
        val item = db.insertOrThrow("items", null, values)

        resolver.query(
            Uri.parse("content://mms/part"),
            arrayOf(
                Telephony.Mms.Part._ID, Telephony.Mms.Part.SEQ, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.NAME,
                Telephony.Mms.Part.CONTENT_ID, Telephony.Mms.Part.CHARSET, Telephony.Mms.Part.TEXT,
            ),
            "${Telephony.Mms.Part.MSG_ID} = ?", arrayOf(m.id.toString()), "${Telephony.Mms.Part.SEQ} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val type = c.getString(2).orEmpty()
                if (type == "application/smil") continue // layout only; every app copes without it
                val partUri = Uri.parse("content://mms/part/${c.getLong(0)}")
                val pv = ContentValues().apply {
                    put("item", item)
                    put("seq", c.getInt(1))
                    put("content_type", type)
                    put("name", c.getString(3))
                    put("content_id", c.getString(4)?.trim('<', '>'))
                }
                if (type.lowercase().startsWith("text/plain")) {
                    val text = c.getString(6) ?: resolver.openInputStream(partUri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    pv.put("text", text.orEmpty())
                } else {
                    val file = File(files, "p-${UUID.randomUUID()}")
                    written += file
                    val copied = resolver.openInputStream(partUri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
                    // A photo we can't read would be lost on restore: keep the original instead.
                    if (copied == null) throw java.io.IOException("Couldn't read MMS part ${c.getLong(0)}")
                    pv.put("file", file.name)
                }
                db.insertOrThrow("parts", null, pv)
            }
        }
        return true
    }

    /** What's waiting, newest delete first. [classify] picks each chat's avatar colour. */
    fun list(classify: (String, String) -> Category): List<DeletedChat> = synchronized(lock) {
        val out = ArrayList<DeletedChat>()
        db.rawQuery(
            """
            SELECT b.id, b.chat, b.deleted_at, COUNT(i.id),
                   (SELECT body FROM items WHERE batch = b.id ORDER BY date DESC LIMIT 1),
                   (SELECT kind FROM items WHERE batch = b.id ORDER BY date DESC LIMIT 1),
                   (SELECT GROUP_CONCAT(p.content_type, '|') FROM parts p
                      WHERE p.item = (SELECT id FROM items WHERE batch = b.id ORDER BY date DESC LIMIT 1))
            FROM batches b JOIN items i ON i.batch = b.id
            GROUP BY b.id ORDER BY b.deleted_at DESC, b.id DESC
            """.trimIndent(), null,
        ).use { c ->
            while (c.moveToNext()) {
                val chat = c.getString(1).orEmpty()
                val body = c.getString(4).orEmpty()
                val snippet = body.ifBlank {
                    if (c.getInt(5) != KIND_MMS) "" else {
                        val types = c.getString(6).orEmpty().split('|').map { it.trim() }
                            .filter { it.isNotEmpty() && !it.startsWith("text/plain") && it != "application/smil" }
                        app.sandesh.core.AttachmentLabel.of(types).ifEmpty { "📎 Attachment" }
                    }
                }
                out += DeletedChat(c.getLong(0), chat, snippet, c.getInt(3), c.getLong(2), classify(chat, body))
            }
        }
        out
    }

    /** Puts these deletes back in the SMS database. Returns how many messages came back. */
    fun restore(batches: Collection<Long>): Int = synchronized(lock) {
        val mms = MmsStore(context)
        val stars = Starred.get(context)
        var restored = 0
        val newStars = HashSet<String>()
        batches.forEach { batch ->
            val items = buildList {
                db.rawQuery("SELECT id FROM items WHERE batch = ? ORDER BY date ASC", arrayOf(batch.toString())).use { c ->
                    while (c.moveToNext()) add(c.getLong(0))
                }
            }
            items.forEach { item ->
                db.rawQuery("SELECT * FROM items WHERE id = ?", arrayOf(item.toString())).use { c ->
                    if (!c.moveToFirst()) return@use null
                    val key = runCatching { if (c.int("kind") == KIND_MMS) restoreMms(mms, c, item) else restoreSms(c) }
                        .onFailure { android.util.Log.w("SandeshBin", "couldn't restore", it) }
                        .getOrNull()
                    if (key != null) {
                        restored++
                        if (c.int("starred") == 1) newStars += key
                    }
                    key
                }?.let { forgetItem(item) }
            }
            // Anything that couldn't go back stays here, so nothing is lost.
            db.delete("batches", "id = ? AND NOT EXISTS (SELECT 1 FROM items WHERE batch = ?)", arrayOf(batch.toString(), batch.toString()))
        }
        if (newStars.isNotEmpty()) stars.add(newStars)
        restored
    }

    /** Writes one SMS back. Returns its new star key, or null if Android refused it. */
    private fun restoreSms(c: Cursor): String? {
        val type = c.int("type").let {
            // Never put a message back where it might be sent again.
            if (it == Telephony.Sms.MESSAGE_TYPE_OUTBOX || it == Telephony.Sms.MESSAGE_TYPE_QUEUED) Telephony.Sms.MESSAGE_TYPE_FAILED else it
        }
        val date = c.long("date")
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, c.str("address"))
            put(Telephony.Sms.BODY, c.str("body"))
            put(Telephony.Sms.DATE, date)
            put(Telephony.Sms.DATE_SENT, c.long("date_sent"))
            put(Telephony.Sms.TYPE, type)
            put(Telephony.Sms.STATUS, c.int("status"))
            put(Telephony.Sms.READ, c.int("read"))
            put(Telephony.Sms.SEEN, 1)
            c.intOrNull("sub_id")?.let { put(Telephony.Sms.SUBSCRIPTION_ID, it) }
            c.str("service_center")?.let { put(Telephony.Sms.SERVICE_CENTER, it) }
        }
        val uri = resolver.insert(Telephony.Sms.CONTENT_URI, values) ?: return null
        return "s${uri.lastPathSegment}@$date"
    }

    private fun restoreMms(mms: MmsStore, c: Cursor, item: Long): String? {
        val parts = ArrayList<StreamingMmsPart>()
        db.rawQuery("SELECT * FROM parts WHERE item = ? ORDER BY seq ASC", arrayOf(item.toString())).use { p ->
            while (p.moveToNext()) {
                val type = p.str("content_type").orEmpty()
                val fileName = p.str("file")
                if (fileName != null) {
                    val file = File(files, fileName)
                    // Never silently drop a missing attachment and delete the bin entry.
                    if (!file.exists()) return null
                    parts += StreamingMmsPart(type, file = file, name = p.str("name"), contentId = p.str("content_id"))
                } else {
                    val text = p.str("text") ?: continue
                    parts += StreamingMmsPart(type, text = text, name = p.str("name"), contentId = p.str("content_id"))
                }
            }
        }
        val from = c.str("address").orEmpty()
        val to = c.str("mms_to").orEmpty().split('\n').filter { it.isNotBlank() }
        val box = c.int("mms_box")
        val incoming = box == Telephony.Mms.MESSAGE_BOX_INBOX
        val participants = splitRecipients(c.str("participants").orEmpty()).toSet()
            .ifEmpty { (if (incoming) listOf(from) else to).filter { it.isNotBlank() }.toSet() }
        if (participants.isEmpty()) return null
        val date = c.long("date")
        val restoredBox = if (box == Telephony.Mms.MESSAGE_BOX_OUTBOX) MmsStore.BOX_FAILED else box
        val uri = mms.insertStreaming(
            box = restoredBox,
            from = from.takeIf { incoming && it.isNotBlank() },
            to = to,
            parts = parts,
            participants = participants,
            dateMillis = date,
            sentDateSeconds = c.long("date_sent").takeIf { it > 0 },
            subject = c.str("subject"),
            subId = c.intOrNull("sub_id"),
        ) ?: return null
        resolver.update(uri, ContentValues().apply {
            put(Telephony.Mms.READ, c.int("read"))
            put(Telephony.Mms.SEEN, 1)
        }, null, null)
        // MMS dates are kept in seconds, so the star key uses the rounded time, as MessageStore reads it.
        return "m${uri.lastPathSegment}@${date / 1000 * 1000}"
    }

    /** Removes these deletes for good. */
    fun deleteForever(batches: Collection<Long>) = synchronized(lock) {
        batches.forEach { b ->
            val items = buildList {
                db.rawQuery("SELECT id FROM items WHERE batch = ?", arrayOf(b.toString())).use { c -> while (c.moveToNext()) add(c.getLong(0)) }
            }
            items.forEach(::forgetItem)
            db.delete("batches", "id = ?", arrayOf(b.toString()))
        }
    }

    fun empty() = synchronized(lock) { deleteForever(allBatches()) }

    /** Removes what has been here for more than 30 days, and sweeps any unreferenced orphan files. */
    fun purgeExpired(now: Long = System.currentTimeMillis()) = synchronized(lock) {
        val old = ArrayList<Long>()
        db.rawQuery("SELECT id FROM batches WHERE deleted_at < ?", arrayOf((now - KEEP_MILLIS).toString())).use { c ->
            while (c.moveToNext()) old += c.getLong(0)
        }
        if (old.isNotEmpty()) deleteForever(old)
        sweepOrphanFiles()
    }

    private fun sweepOrphanFiles() {
        val referenced = HashSet<String>()
        db.rawQuery("SELECT file FROM parts WHERE file IS NOT NULL", null).use { c ->
            while (c.moveToNext()) referenced += c.getString(0)
        }
        files.listFiles()?.forEach { f ->
            if (f.name !in referenced) f.delete()
        }
    }

    private fun allBatches(): List<Long> = buildList {
        db.rawQuery("SELECT id FROM batches", null).use { c -> while (c.moveToNext()) add(c.getLong(0)) }
    }

    private fun forgetItem(item: Long) {
        val toDelete = ArrayList<File>()
        db.beginTransaction()
        try {
            db.rawQuery("SELECT file FROM parts WHERE item = ? AND file IS NOT NULL", arrayOf(item.toString())).use { c ->
                while (c.moveToNext()) toDelete += File(files, c.getString(0))
            }
            db.delete("parts", "item = ?", arrayOf(item.toString()))
            db.delete("items", "id = ?", arrayOf(item.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        toDelete.forEach { it.delete() }
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, "recently_deleted.db", null, 1) {
        override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(false) }
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE batches (id INTEGER PRIMARY KEY AUTOINCREMENT, deleted_at INTEGER NOT NULL, chat TEXT)")
            db.execSQL(
                """
                CREATE TABLE items (id INTEGER PRIMARY KEY AUTOINCREMENT, batch INTEGER NOT NULL, kind INTEGER NOT NULL,
                  address TEXT, body TEXT, date INTEGER NOT NULL, date_sent INTEGER, type INTEGER, status INTEGER,
                  read INTEGER, starred INTEGER, sub_id INTEGER, service_center TEXT,
                  mms_box INTEGER, mms_to TEXT, participants TEXT, subject TEXT)
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX items_batch ON items(batch)")
            db.execSQL(
                "CREATE TABLE parts (id INTEGER PRIMARY KEY AUTOINCREMENT, item INTEGER NOT NULL, seq INTEGER, " +
                    "content_type TEXT, name TEXT, content_id TEXT, text TEXT, file TEXT)"
            )
            db.execSQL("CREATE INDEX parts_item ON parts(item)")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    companion object {
        const val DAY = 86_400_000L
        const val KEEP_DAYS = 30
        const val KEEP_MILLIS = KEEP_DAYS * DAY
        private const val KIND_SMS = 0
        private const val KIND_MMS = 1
        private const val ADDR_FROM = 137
        private const val ADDR_TO = 151
        private const val ADDR_CC = 130

        @Volatile private var instance: RecentlyDeleted? = null

        fun get(context: Context): RecentlyDeleted = instance ?: synchronized(this) {
            instance ?: RecentlyDeleted(context.applicationContext).also { instance = it }
        }

        /** For tests: each one gets a fresh app. */
        internal fun resetForTests() { instance = null }

        /** Runs on app start and via maintenance jobs, whether or not the feature is on, so nothing outstays 30 days. */
        fun purge(context: Context) {
            runCatching { get(context).purgeExpired() }
        }
    }
}

private fun Cursor.str(col: String): String? = getColumnIndex(col).let { if (it < 0 || isNull(it)) null else getString(it) }
private fun Cursor.long(col: String): Long = getColumnIndex(col).let { if (it < 0 || isNull(it)) 0L else getLong(it) }
private fun Cursor.int(col: String): Int = getColumnIndex(col).let { if (it < 0 || isNull(it)) 0 else getInt(it) }
private fun Cursor.intOrNull(col: String): Int? = getColumnIndex(col).let { if (it < 0 || isNull(it)) null else getInt(it) }

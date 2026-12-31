package app.sandesh.testing

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.Telephony
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowContentResolver
import java.io.File

/**
 * A stand-in for Android's shared message database (the Telephony provider), close enough to
 * the real one for Sandesh's reads and writes: SMS, MMS with parts (including part files) and
 * addresses, and threads with canonical addresses. Like the real provider, it gives each new SMS
 * or MMS the thread for its address, and deleting a thread deletes its SMS and MMS together.
 *
 * Register it with [install]; one instance serves the "sms", "mms" and "mms-sms" authorities.
 * Receivers and the inbox reach it from several threads at once, so every call is serialized,
 * and every write notifies observers, as the real provider does. Call [shutdown] after the test.
 */
class FakeTelephonyProvider : ContentProvider() {
    lateinit var db: SQLiteDatabase
    private lateinit var partDir: File

    override fun onCreate(): Boolean {
        db = SQLiteDatabase.create(null)
        db.execSQL(
            "CREATE TABLE sms (_id INTEGER PRIMARY KEY AUTOINCREMENT, thread_id INTEGER, address TEXT, person INTEGER, " +
                "body TEXT, date INTEGER, date_sent INTEGER DEFAULT 0, type INTEGER DEFAULT 1, status INTEGER DEFAULT -1, " +
                "read INTEGER DEFAULT 0, seen INTEGER DEFAULT 0, sub_id INTEGER DEFAULT -1, service_center TEXT, " +
                "protocol INTEGER, reply_path_present INTEGER, subject TEXT, locked INTEGER DEFAULT 0, error_code INTEGER DEFAULT 0, " +
                "creator TEXT)"
        )
        db.execSQL(
            "CREATE TABLE pdu (_id INTEGER PRIMARY KEY AUTOINCREMENT, thread_id INTEGER, date INTEGER, date_sent INTEGER DEFAULT 0, " +
                "msg_box INTEGER, read INTEGER DEFAULT 0, seen INTEGER DEFAULT 0, m_type INTEGER, v INTEGER, ct_t TEXT, " +
                "m_id TEXT, tr_id TEXT, sub TEXT, sub_cs INTEGER, sub_id INTEGER DEFAULT -1, text_only INTEGER DEFAULT 0, " +
                "m_size INTEGER, exp INTEGER, pri INTEGER, rr INTEGER, d_rpt INTEGER, locked INTEGER DEFAULT 0, " +
                "st INTEGER, resp_st INTEGER, ct_l TEXT, creator TEXT)"
        )
        db.execSQL(
            "CREATE TABLE part (_id INTEGER PRIMARY KEY AUTOINCREMENT, mid INTEGER, seq INTEGER DEFAULT 0, ct TEXT, name TEXT, " +
                "chset INTEGER, cd TEXT, fn TEXT, cid TEXT, cl TEXT, ctt_s INTEGER, ctt_t TEXT, _data TEXT, text TEXT)"
        )
        db.execSQL("CREATE TABLE addr (_id INTEGER PRIMARY KEY AUTOINCREMENT, msg_id INTEGER, contact_id INTEGER, address TEXT, type INTEGER, charset INTEGER)")
        db.execSQL("CREATE TABLE canonical_addresses (_id INTEGER PRIMARY KEY AUTOINCREMENT, address TEXT)")
        db.execSQL("CREATE TABLE threads (_id INTEGER PRIMARY KEY AUTOINCREMENT, recipient_ids TEXT)")
        partDir = File(context!!.cacheDir, "fake-mms-parts-${System.nanoTime()}").apply { mkdirs() }
        return true
    }

    // --- Threads ---

    /** The thread for exactly these recipients, made on first use (like Threads.getOrCreateThreadId). */
    @Synchronized
    fun threadFor(recipients: Collection<String>): Long {
        val ids = recipients.map { it.trim() }.filter { it.isNotEmpty() }.distinct().map(::canonicalId).sorted()
        val key = ids.joinToString(" ")
        db.rawQuery("SELECT _id FROM threads WHERE recipient_ids = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        return db.insert("threads", null, ContentValues().apply { put("recipient_ids", key) })
    }

    private fun canonicalId(address: String): Long {
        db.rawQuery("SELECT _id FROM canonical_addresses WHERE address = ?", arrayOf(address)).use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        return db.insert("canonical_addresses", null, ContentValues().apply { put("address", address) })
    }

    // --- Routing ---

    private sealed interface Target
    private data class Table(val name: String, val id: Long?, val extraWhere: String? = null) : Target
    private data object ThreadId : Target
    private data class Conversations(val id: Long?) : Target

    private fun route(uri: Uri): Target {
        val seg = uri.pathSegments
        return when (uri.authority) {
            "sms" -> when {
                seg.isEmpty() -> Table("sms", null)
                seg[0].toLongOrNull() != null -> Table("sms", seg[0].toLong())
                else -> Table("sms", seg.getOrNull(1)?.toLongOrNull(), boxWhere(seg[0]))
            }
            "mms" -> when {
                seg.isEmpty() -> Table("pdu", null)
                seg[0] == "part" -> Table("part", seg.getOrNull(1)?.toLongOrNull())
                seg[0] in MMS_BOXES -> Table("pdu", seg.getOrNull(1)?.toLongOrNull(), "msg_box = ${MMS_BOXES.getValue(seg[0])}")
                seg.size >= 2 && seg[1] == "part" -> Table("part", null, "mid = ${seg[0].toLong()}")
                seg.size >= 2 && seg[1] == "addr" -> Table("addr", null, "msg_id = ${seg[0].toLong()}")
                seg[0].toLongOrNull() != null -> Table("pdu", seg[0].toLong())
                else -> Table("pdu", seg.getOrNull(1)?.toLongOrNull())
            }
            "mms-sms" -> when (seg.firstOrNull()) {
                "threadID" -> ThreadId
                "canonical-addresses" -> Table("canonical_addresses", null)
                "conversations" -> Conversations(seg.getOrNull(1)?.toLongOrNull())
                else -> error("FakeTelephonyProvider: unsupported $uri")
            }
            else -> error("FakeTelephonyProvider: unsupported $uri")
        }
    }

    private fun boxWhere(box: String): String? = when (box) {
        "inbox" -> "type = ${Telephony.Sms.MESSAGE_TYPE_INBOX}"
        "sent" -> "type = ${Telephony.Sms.MESSAGE_TYPE_SENT}"
        "outbox" -> "type = ${Telephony.Sms.MESSAGE_TYPE_OUTBOX}"
        "failed" -> "type = ${Telephony.Sms.MESSAGE_TYPE_FAILED}"
        else -> null
    }

    private fun boxType(uri: Uri): Int? = when (uri.pathSegments.firstOrNull()) {
        "inbox" -> Telephony.Sms.MESSAGE_TYPE_INBOX
        "sent" -> Telephony.Sms.MESSAGE_TYPE_SENT
        "outbox" -> Telephony.Sms.MESSAGE_TYPE_OUTBOX
        else -> null
    }

    private fun where(t: Table, selection: String?): String? =
        listOfNotNull(selection?.let { "($it)" }, t.id?.let { "_id = $it" }, t.extraWhere).joinToString(" AND ").ifEmpty { null }

    @Synchronized
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        return when (val t = route(uri)) {
            is Table -> db.query(t.name, projection, where(t, selection), args, null, null, sort)
            ThreadId -> MatrixCursor(arrayOf("_id")).apply { addRow(arrayOf(threadFor(uri.getQueryParameters("recipient")))) }
            is Conversations -> db.query(
                "threads",
                projection?.map { if (it == Telephony.Threads.RECIPIENT_IDS) "recipient_ids" else it }?.toTypedArray(),
                listOfNotNull(selection, t.id?.let { "_id = $it" }).joinToString(" AND ").ifEmpty { null },
                args, null, null, sort,
            )
        }
    }

    @Synchronized
    override fun insert(uri: Uri, values: ContentValues?): Uri? = insertRow(uri, values)?.also { changed(it) }

    private fun insertRow(uri: Uri, values: ContentValues?): Uri? {
        val v = ContentValues(values ?: ContentValues())
        return when (val t = route(uri)) {
            is Table -> when (t.name) {
                "sms" -> {
                    boxType(uri)?.let { v.put(Telephony.Sms.TYPE, it) }
                    if (!v.containsKey(Telephony.Sms.THREAD_ID)) {
                        v.put(Telephony.Sms.THREAD_ID, threadFor(listOf(v.getAsString(Telephony.Sms.ADDRESS).orEmpty())))
                    }
                    ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, db.insertOrThrow("sms", null, v))
                }
                "pdu" -> {
                    MMS_BOXES[uri.pathSegments.firstOrNull()]?.let { v.put(Telephony.Mms.MESSAGE_BOX, it) }
                    ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, db.insertOrThrow("pdu", null, v))
                }
                "part" -> {
                    t.extraWhere?.substringAfter("mid = ")?.toLongOrNull()?.let { v.put(Telephony.Mms.Part.MSG_ID, it) }
                    val id = db.insertOrThrow("part", null, v)
                    Uri.parse("content://mms/part/$id")
                }
                "addr" -> {
                    t.extraWhere?.substringAfter("msg_id = ")?.toLongOrNull()?.let { v.put(Telephony.Mms.Addr.MSG_ID, it) }
                    val id = db.insertOrThrow("addr", null, v)
                    Uri.parse("content://mms/${v.getAsString(Telephony.Mms.Addr.MSG_ID)}/addr/$id")
                }
                else -> null
            }
            else -> null
        }
    }

    @Synchronized
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int =
        when (val t = route(uri)) {
            is Table -> db.update(t.name, values, where(t, selection), args)
            else -> 0
        }.also { if (it > 0) changed(uri) }

    /** Makes deletes by selection throw, as when the SMS role was just taken away. */
    @Volatile var refuseDeletes = false

    @Synchronized
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int {
        if (refuseDeletes && selection != null) throw SecurityException("not the default SMS app")
        db.beginTransaction()
        try {
            return deleteRows(uri, selection, args).also { db.setTransactionSuccessful(); if (it > 0) changed(uri) }
        } finally {
            db.endTransaction()
        }
    }

    private fun deleteRows(uri: Uri, selection: String?, args: Array<out String>?): Int =
        when (val t = route(uri)) {
            is Table -> when (t.name) {
                "pdu" -> {
                    val ids = idsOf("pdu", where(t, selection), args)
                    ids.forEach(::deleteMmsChildren)
                    db.delete("pdu", where(t, selection), args)
                }
                else -> db.delete(t.name, where(t, selection), args)
            }
            is Conversations -> {
                val id = t.id ?: return 0
                idsOf("pdu", "thread_id = $id", null).forEach(::deleteMmsChildren)
                db.delete("sms", "thread_id = $id", null) + db.delete("pdu", "thread_id = $id", null)
            }
            ThreadId -> 0
        }

    /** Tells observers, like the real provider: the changed URI, and the combined SMS+MMS one. */
    private fun changed(uri: Uri) {
        val resolver = context?.contentResolver ?: return
        resolver.notifyChange(uri, null)
        resolver.notifyChange(Telephony.MmsSms.CONTENT_URI, null)
    }

    private fun idsOf(table: String, where: String?, args: Array<out String>?): List<Long> =
        db.query(table, arrayOf("_id"), where, args, null, null, null).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0)) }
        }

    private fun deleteMmsChildren(mmsId: Long) {
        idsOf("part", "mid = $mmsId", null).forEach { partFile(it).delete() }
        db.delete("part", "mid = $mmsId", null)
        db.delete("addr", "msg_id = $mmsId", null)
    }

    fun partFile(partId: Long) = File(partDir, "part-$partId")

    @Synchronized
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val t = route(uri) as? Table
        val partId = t?.takeIf { it.name == "part" }?.id ?: throw java.io.FileNotFoundException(uri.toString())
        val file = partFile(partId)
        if ('w' in mode) file.createNewFile() else if (!file.exists()) throw java.io.FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    override fun getType(uri: Uri): String? = null

    /** Closes the database and deletes the part files. */
    override fun shutdown() {
        // Compose posts "state changed" to the main thread and waits for it for ever: one dropped with
        // this test's main thread would leave every later screen test in this JVM never idle.
        runCatching { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
        close()
    }

    @Synchronized
    private fun close() {
        runCatching { db.close() }
        partDir.deleteRecursively()
    }

    // --- Helpers for assertions ---

    @Synchronized
    fun rows(table: String, where: String? = null, orderBy: String = "_id"): List<Map<String, String?>> =
        db.rawQuery("SELECT * FROM $table" + (where?.let { " WHERE $it" } ?: "") + " ORDER BY $orderBy", null).use { c ->
            buildList {
                while (c.moveToNext()) add((0 until c.columnCount).associate { c.getColumnName(it) to if (c.isNull(it)) null else c.getString(it) })
            }
        }

    @Synchronized
    fun count(table: String, where: String? = null): Int =
        db.rawQuery("SELECT COUNT(*) FROM $table" + (where?.let { " WHERE $it" } ?: ""), null).use { it.moveToFirst(); it.getInt(0) }

    companion object {
        private val MMS_BOXES = mapOf(
            "inbox" to Telephony.Mms.MESSAGE_BOX_INBOX, "sent" to Telephony.Mms.MESSAGE_BOX_SENT,
            "drafts" to Telephony.Mms.MESSAGE_BOX_DRAFTS, "outbox" to Telephony.Mms.MESSAGE_BOX_OUTBOX,
        )

        fun install(): FakeTelephonyProvider {
            val info = android.content.pm.ProviderInfo().apply { authority = "sms;mms;mms-sms" }
            val provider = Robolectric.buildContentProvider(FakeTelephonyProvider::class.java).create(info).get()
            listOf("sms", "mms", "mms-sms").forEach { ShadowContentResolver.registerProviderInternal(it, provider) }
            return provider
        }
    }
}

/**
 * Android's blocked-numbers list, as BlockedNumberContract.isBlocked asks it (by a provider call).
 * Register with [install].
 */
class FakeBlockedNumbersProvider : ContentProvider() {
    val blocked = mutableSetOf<String>()
    private val ids = LinkedHashMap<String, Long>()
    private fun idOf(number: String) = ids.getOrPut(number) { ids.size + 1L }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle = Bundle().apply {
        when (method) {
            "is_blocked" -> putBoolean("blocked", arg in blocked)
            "can_current_user_block_numbers" -> putBoolean("can_block", true)
        }
    }

    override fun onCreate() = true
    /** A row keeps its id when others go, as in a real table. */
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? =
        android.database.MatrixCursor(arrayOf("_id", "original_number")).apply {
            blocked.forEach { number -> addRow(arrayOf<Any>(idOf(number), number)) }
        }
    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        val number = values?.getAsString("original_number") ?: return null
        blocked += number
        return ContentUris.withAppendedId(uri, idOf(number))
    }
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0
    override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int {
        val number = blocked.firstOrNull { idOf(it) == ContentUris.parseId(uri) } ?: return 0
        blocked -= number
        return 1
    }
    override fun getType(uri: Uri): String? = null

    companion object {
        fun install(vararg numbers: String): FakeBlockedNumbersProvider {
            val info = android.content.pm.ProviderInfo().apply { authority = "com.android.blockednumber" }
            val provider = Robolectric.buildContentProvider(FakeBlockedNumbersProvider::class.java).create(info).get()
            provider.blocked += numbers
            ShadowContentResolver.registerProviderInternal("com.android.blockednumber", provider)
            return provider
        }
    }
}

/** Waits for work a receiver hands to a background thread, failing after [timeoutMs]. */
fun eventually(timeoutMs: Long = 5_000, check: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < end) {
        if (runCatching(check).getOrDefault(false)) return
        Thread.sleep(20)
    }
    throw AssertionError("condition not met within ${timeoutMs}ms")
}

/**
 * Forgets the app's cached singletons, so each test starts from a fresh install. Robolectric
 * gives every test new preferences and databases, but `object`s and companions outlive a test.
 */
fun resetAppSingletons() {
    app.sandesh.data.SavedOverrides.resetForTests()
    app.sandesh.settings.Prefs.resetForTests()
    app.sandesh.data.SpamFilter.resetForTests()
    app.sandesh.data.Starred.resetForTests()
    app.sandesh.data.Pinned.resetForTests()
    app.sandesh.data.Drafts.resetForTests()
    app.sandesh.data.FinanceCache.resetForTests()
    app.sandesh.data.Contacts.clearCache() // screenshot tests preload sample contact names
    app.sandesh.data.SandeshIndex.resetForTests()
    app.sandesh.data.RecentlyDeleted.resetForTests()
    app.sandesh.notify.VisibleChat.resetForTests()
    // FileProvider (AndroidX) remembers each test's temporary cache folder and has no reset of its own.
    (androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>).clear()
}

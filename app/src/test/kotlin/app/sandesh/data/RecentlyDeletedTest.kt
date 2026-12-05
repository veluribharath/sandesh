package app.sandesh.data

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.Telephony
import app.sandesh.core.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Delete -> Recently deleted -> Restore, against a stand-in for Android's SMS database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecentlyDeletedTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var sms: FakeSmsProvider

    @Before fun setUp() {
        RecentlyDeleted.resetForTests()
        sms = Robolectric.setupContentProvider(FakeSmsProvider::class.java, "sms")
    }

    private fun insert(address: String, body: String, date: Long, type: Int, read: Int) =
        context.contentResolver.insert(Telephony.Sms.CONTENT_URI, ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address); put(Telephony.Sms.BODY, body); put(Telephony.Sms.DATE, date)
            put(Telephony.Sms.DATE_SENT, date - 5000); put(Telephony.Sms.TYPE, type); put(Telephony.Sms.READ, read)
            put(Telephony.Sms.SUBSCRIPTION_ID, 2)
        })!!

    private fun rows(): List<Map<String, Any?>> = sms.db.rawQuery("SELECT * FROM sms ORDER BY date", null).use { c ->
        buildList { while (c.moveToNext()) add((0 until c.columnCount).associate { c.getColumnName(it) to if (c.isNull(it)) null else c.getString(it) }) }
    }

    @Test fun deleteThenRestoreKeepsDatesAddressesAndState() {
        val store = MessageStore(context)
        val bin = RecentlyDeleted.get(context)
        bin.empty()
        val first = insert("+919811111111", "Reached home", 1_700_000_000_000, Telephony.Sms.MESSAGE_TYPE_INBOX, 0)
        insert("+919811111111", "Good night", 1_700_000_600_000, Telephony.Sms.MESSAGE_TYPE_SENT, 1)
        val before = rows()
        Starred.get(context).toggle(store.messages(1).filter { it.id == ContentUris.parseId(first) })

        val batches = bin.moveThreads(store, listOf(1L))
        assertEquals(1, batches.size)
        assertTrue("messages leave the SMS database", rows().isEmpty())
        val listed = bin.list { _, _ -> Category.PERSONAL }
        assertEquals(1, listed.size)
        assertEquals(2, listed[0].messages)
        assertEquals("Good night", listed[0].snippet)
        assertEquals(30, listed[0].daysLeft(listed[0].deletedAt))

        assertEquals(2, bin.restore(batches))
        val after = rows()
        val cols = listOf("address", "body", "date", "date_sent", "type", "read", "sub_id")
        assertEquals(before.map { r -> cols.map { r[it] } }, after.map { r -> cols.map { r[it] } })
        assertTrue("bin is empty after restore", bin.list { _, _ -> Category.PERSONAL }.isEmpty())
        // The star follows the message to its new row.
        assertTrue(Starred.get(context).keys.contains("s${after[0]["_id"]}@1700000000000"))
    }

    @Test fun purgeRemovesOnlyExpired() {
        val store = MessageStore(context)
        val bin = RecentlyDeleted.get(context)
        bin.empty()
        insert("+919822222222", "Old", 1_700_000_000_000, Telephony.Sms.MESSAGE_TYPE_INBOX, 1)
        bin.moveThreads(store, listOf(1L))
        bin.purgeExpired(System.currentTimeMillis() + 29 * RecentlyDeleted.DAY)
        assertEquals(1, bin.list { _, _ -> Category.PERSONAL }.size)
        bin.purgeExpired(System.currentTimeMillis() + 31 * RecentlyDeleted.DAY)
        assertTrue(bin.list { _, _ -> Category.PERSONAL }.isEmpty())
    }

    @Test fun outboxNeverComesBackAsOutbox() {
        val store = MessageStore(context)
        val bin = RecentlyDeleted.get(context)
        bin.empty()
        insert("+919833333333", "Sending...", 1_700_000_000_000, Telephony.Sms.MESSAGE_TYPE_OUTBOX, 1)
        bin.restore(bin.moveThreads(store, listOf(1L)))
        assertEquals(Telephony.Sms.MESSAGE_TYPE_FAILED.toString(), rows().single()["type"])
    }
}

/** Just enough of Android's SMS provider: one thread, insert, query, delete by id. */
class FakeSmsProvider : ContentProvider() {
    lateinit var db: SQLiteDatabase

    override fun onCreate(): Boolean {
        db = SQLiteDatabase.create(null)
        db.execSQL(
            "CREATE TABLE sms (_id INTEGER PRIMARY KEY AUTOINCREMENT, thread_id INTEGER DEFAULT 1, address TEXT, body TEXT, " +
                "date INTEGER, date_sent INTEGER, type INTEGER DEFAULT 1, status INTEGER DEFAULT -1, read INTEGER DEFAULT 0, " +
                "seen INTEGER DEFAULT 0, sub_id INTEGER, service_center TEXT)"
        )
        return true
    }

    private fun idOf(uri: Uri) = uri.lastPathSegment?.toLongOrNull()

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        val id = idOf(uri)
        val where = listOfNotNull(selection, id?.let { "_id = $it" }).joinToString(" AND ").ifEmpty { null }
        return db.query("sms", projection, where, args, null, null, sort)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri =
        ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, db.insert("sms", null, values))

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int =
        idOf(uri)?.let { db.delete("sms", "_id = ?", arrayOf(it.toString())) } ?: db.delete("sms", selection, args)

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    override fun getType(uri: Uri): String? = null
}

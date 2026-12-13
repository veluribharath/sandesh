package app.sandesh.data

import android.content.ContentUris
import android.content.ContentValues
import android.provider.Telephony
import app.sandesh.core.mms.Charsets
import app.sandesh.core.mms.MmsPart
import app.sandesh.testing.FakeTelephonyProvider
import app.sandesh.testing.resetAppSingletons
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Saving and reading MMS (photos, group messages, RCS business cards) in Android's MMS tables. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MmsStoreTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: FakeTelephonyProvider
    private lateinit var mms: MmsStore

    @Before fun setUp() {
        resetAppSingletons()
        db = FakeTelephonyProvider.install()
        mms = MmsStore(context)
    }

    @After fun tearDown() = db.shutdown()

    private val photo = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 10, 20, 30, 0xFF.toByte(), 0xD9.toByte())
    private fun text(s: String) = MmsPart("text/plain", s.toByteArray(), Charsets.UTF8)

    @Test fun incomingPhotoMmsRoundTrips() {
        val uri = mms.insert(
            box = Telephony.Mms.MESSAGE_BOX_INBOX, from = "+919811111111", to = listOf("+919800000000"),
            parts = listOf(MmsPart("application/smil", "<smil/>".toByteArray()), text("Look at this"), MmsPart("image/jpeg", photo, name = "cat.jpg", contentId = "cat")),
            participants = setOf("+919811111111"), dateMillis = 1_700_000_000_000, sentDateSeconds = 1_699_999_990,
            messageId = "mid-1", transactionId = "tx-1", subject = "Cat", subId = 2,
        )!!
        val id = ContentUris.parseId(uri)
        val pdu = db.rows("pdu").single()
        assertEquals("1700000000", pdu["date"]) // MMS dates are stored in seconds
        assertEquals("1699999990", pdu["date_sent"])
        assertEquals("0", pdu["read"])
        assertEquals("132", pdu["m_type"]) // m-retrieve-conf
        assertEquals("0", pdu["text_only"])
        assertEquals("Cat", pdu["sub"])
        assertEquals("2", pdu["sub_id"])
        assertEquals(db.threadFor(listOf("+919811111111")).toString(), pdu["thread_id"])

        val row = mms.rows(null, null).single()
        assertEquals(1_700_000_000_000, row.date)
        assertEquals(Telephony.Mms.MESSAGE_BOX_INBOX, row.box)

        val (body, attachments) = mms.content(id)
        assertEquals("Look at this", body)
        assertEquals(listOf("image/jpeg"), attachments.map { it.contentType })
        assertTrue(attachments.single().isImage)
        // The photo's bytes land in the part file, unchanged.
        val stored = context.contentResolver.openInputStream(attachments.single().uri)!!.use { it.readBytes() }
        assertArrayEquals(photo, stored)
        assertEquals("+919811111111", mms.sender(id))
        assertEquals(listOf("137", "151"), db.rows("addr", "msg_id = $id").map { it["type"] })
    }

    @Test fun outgoingGroupMmsIsReadTextOnlyAndHasNoSender() {
        val to = listOf("+919811111111", "+919822222222")
        val uri = mms.insert(Telephony.Mms.MESSAGE_BOX_OUTBOX, from = null, to = to, parts = listOf(text("Hi all")), participants = to.toSet())!!
        val pdu = db.rows("pdu").single()
        assertEquals("1", pdu["read"])
        assertEquals("128", pdu["m_type"]) // m-send-req
        assertEquals("1", pdu["text_only"])
        assertEquals(db.threadFor(to).toString(), pdu["thread_id"])
        val id = ContentUris.parseId(uri)
        // Android expects a placeholder "from" on our own MMS; it fills in our number when sending.
        assertEquals("insert-address-token", mms.sender(id))
        assertEquals(to, db.rows("addr", "msg_id = $id AND type = 151").map { it["address"] })
    }

    @Test fun aFailedPartWriteLeavesNoHalfSavedMms() {
        // The photo will be part 2 (after the text); writing its file fails, like a full disk.
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerOutputStream(
            android.net.Uri.parse("content://mms/part/2"),
            object : java.io.OutputStream() { override fun write(b: Int) = throw java.io.IOException("disk full (test)") },
        )
        try {
            mms.insert(Telephony.Mms.MESSAGE_BOX_INBOX, "+919811111111", emptyList(), listOf(text("hi"), MmsPart("image/jpeg", photo)), setOf("+919811111111"))
            fail("expected the write to fail")
        } catch (expected: Exception) {
        }
        assertEquals(0, db.count("pdu"))
        assertEquals(0, db.count("part"))
    }

    @Test fun rowsSkipDraftsAndDownloadNotifications() {
        fun raw(box: Int, type: Int?, date: Long) = context.contentResolver.insert(Telephony.Mms.CONTENT_URI, ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, 1); put(Telephony.Mms.DATE, date); put(Telephony.Mms.MESSAGE_BOX, box)
            type?.let { put(Telephony.Mms.MESSAGE_TYPE, it) }
        })
        raw(Telephony.Mms.MESSAGE_BOX_INBOX, 132, 1)  // retrieved MMS: shown
        raw(Telephony.Mms.MESSAGE_BOX_SENT, 128, 2)   // sent MMS: shown
        raw(Telephony.Mms.MESSAGE_BOX_INBOX, null, 3) // some phones leave the type empty: shown
        raw(Telephony.Mms.MESSAGE_BOX_INBOX, 130, 4)  // not yet downloaded (notification-ind): hidden
        raw(Telephony.Mms.MESSAGE_BOX_DRAFTS, 128, 5) // draft: hidden
        assertEquals(listOf(3000L, 2000L, 1000L), mms.rows(null, null).map { it.date })
        assertEquals(listOf(1000L, 2000L, 3000L), mms.rows(null, null, ascending = true).map { it.date })
        assertEquals(1, mms.rows(null, null, limit = 1).size)
        assertEquals(listOf(2000L), mms.rows("${Telephony.Mms.MESSAGE_BOX} = ?", arrayOf("2")).map { it.date })
    }

    @Test fun rowsByIdsWorksAcrossBatches() {
        val ids = (1..450).map { i ->
            ContentUris.parseId(context.contentResolver.insert(Telephony.Mms.CONTENT_URI, ContentValues().apply {
                put(Telephony.Mms.THREAD_ID, 1); put(Telephony.Mms.DATE, i); put(Telephony.Mms.MESSAGE_BOX, 1); put(Telephony.Mms.MESSAGE_TYPE, 132)
            })!!)
        }
        assertEquals(450, mms.rowsByIds(ids + ids.take(10)).size)
        assertEquals(5, mms.rowsByIds(ids, limit = 5).size)
        assertTrue(mms.rowsByIds(emptyList()).isEmpty())
    }

    @Test fun richCardWordsAreShownAsTextAndFound() {
        val card = """{"message":{"richCard":{"standaloneCard":{"cardContent":{"title":"Order shipped","description":"Your groceries are on the way"}}}}}"""
        val uri = mms.insert(
            Telephony.Mms.MESSAGE_BOX_INBOX, "bigbasket@rbm.goog", emptyList(),
            listOf(MmsPart("application/vnd.gsma.botmessage.v1.0+json", card.toByteArray())),
            setOf("bigbasket@rbm.goog"),
        )!!
        val id = ContentUris.parseId(uri)
        val (body, attachments) = mms.content(id)
        assertTrue(body, body.contains("Order shipped"))
        assertTrue(attachments.isEmpty())
        assertEquals(setOf(id), mms.searchText("groceries"))
    }

    @Test fun aCardWithNoWordsStaysAnAttachment() {
        val uri = mms.insert(
            Telephony.Mms.MESSAGE_BOX_INBOX, "shop@rbm.goog", emptyList(),
            listOf(MmsPart("application/vnd.gsma.botmessage.v1.0+json", "{}".toByteArray())), setOf("shop@rbm.goog"),
        )!!
        val (body, attachments) = mms.content(ContentUris.parseId(uri))
        assertEquals("", body)
        assertEquals(1, attachments.size)
    }

    @Test fun searchTextMatchesLiterallyAndIgnoresOtherMms() {
        val a = mms.insert(Telephony.Mms.MESSAGE_BOX_INBOX, "+919811111111", emptyList(), listOf(text("Flat 50% off")), setOf("+919811111111"))!!
        mms.insert(Telephony.Mms.MESSAGE_BOX_INBOX, "+919811111111", emptyList(), listOf(text("Flat 500 off")), setOf("+919811111111"))
        assertEquals(setOf(ContentUris.parseId(a)), mms.searchText("50%"))
        assertTrue(mms.searchText("nothing like this").isEmpty())
    }

    @Test fun streamingInsertCopiesFilesWithoutChangingThem() {
        val file = File(context.cacheDir, "restore.jpg").apply { writeBytes(photo) }
        val uri = mms.insertStreaming(
            Telephony.Mms.MESSAGE_BOX_SENT, null, listOf("+919811111111"),
            listOf(StreamingMmsPart("text/plain", text = "restored"), StreamingMmsPart("image/jpeg", file = file, name = "r.jpg")),
            setOf("+919811111111"), dateMillis = 5_000_000,
        )!!
        val (body, attachments) = mms.content(ContentUris.parseId(uri))
        assertEquals("restored", body)
        assertArrayEquals(photo, context.contentResolver.openInputStream(attachments.single().uri)!!.use { it.readBytes() })
    }

    @Test fun streamingInsertWithAMissingFileRollsBack() {
        try {
            mms.insertStreaming(
                Telephony.Mms.MESSAGE_BOX_SENT, null, listOf("+919811111111"),
                listOf(StreamingMmsPart("image/jpeg", file = null)), setOf("+919811111111"), dateMillis = 1,
            )
            fail("expected an error")
        } catch (expected: java.io.IOException) {
        }
        assertEquals(0, db.count("pdu"))
    }

    @Test fun setBoxAndMarkThreadRead() {
        val to = listOf("+919811111111")
        val out = mms.insert(Telephony.Mms.MESSAGE_BOX_OUTBOX, null, to, listOf(text("x")), to.toSet())!!
        mms.setBox(out, Telephony.Mms.MESSAGE_BOX_SENT)
        assertEquals("2", db.rows("pdu").single()["msg_box"])

        mms.insert(Telephony.Mms.MESSAGE_BOX_INBOX, to[0], emptyList(), listOf(text("y")), to.toSet())
        mms.insert(Telephony.Mms.MESSAGE_BOX_INBOX, "+919822222222", emptyList(), listOf(text("z")), setOf("+919822222222"))
        mms.markThreadRead(db.threadFor(to))
        assertEquals(listOf("z"), db.rows("pdu", "read = 0").map { ContentUris.parseId(android.net.Uri.parse("content://mms/${it["_id"]}")) }.map { mms.content(it).first })
    }

    @Test fun threadRecipientsListsEveryConversation() {
        val one = db.threadFor(listOf("+919811111111"))
        val group = db.threadFor(listOf("+919811111111", "+919822222222"))
        val all = threadRecipients(context)
        assertEquals(listOf("+919811111111"), all[one])
        assertEquals(setOf("+919811111111", "+919822222222"), all[group]!!.toSet())
        assertEquals(setOf("+919811111111", "+919822222222"), recipientsForThread(context, group).toSet())
        assertTrue(recipientsForThread(context, 999).isEmpty())
    }

    @Test fun senderOfAnUnknownMmsIsNull() {
        assertNull(mms.sender(12345))
        assertEquals("" to emptyList<Attachment>(), mms.content(12345))
    }
}

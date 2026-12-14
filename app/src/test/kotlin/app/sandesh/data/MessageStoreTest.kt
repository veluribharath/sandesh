package app.sandesh.data

import android.content.ContentUris
import android.content.ContentValues
import android.provider.Telephony
import app.sandesh.core.Category
import app.sandesh.core.mms.Charsets
import app.sandesh.core.mms.MmsPart
import app.sandesh.testing.FakeTelephonyProvider
import app.sandesh.testing.resetAppSingletons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Saving, reading, marking and deleting messages in Android's SMS database. These are the paths
 * where a bug loses, duplicates or misfiles someone's messages, so each one is checked against
 * what ends up in the (fake) database rather than what the app thinks it wrote.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessageStoreTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: FakeTelephonyProvider
    private lateinit var store: MessageStore

    @Before fun setUp() {
        resetAppSingletons()
        db = FakeTelephonyProvider.install()
        store = MessageStore(context)
    }

    @After fun tearDown() = db.shutdown()

    private fun sms(address: String, body: String, date: Long, type: Int = Telephony.Sms.MESSAGE_TYPE_INBOX, read: Int = 1) =
        context.contentResolver.insert(Telephony.Sms.CONTENT_URI, ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address); put(Telephony.Sms.BODY, body); put(Telephony.Sms.DATE, date)
            put(Telephony.Sms.TYPE, type); put(Telephony.Sms.READ, read)
        })!!

    private fun row(uri: android.net.Uri) = db.rows("sms", "_id = ${ContentUris.parseId(uri)}").single()

    // --- Incoming ---

    @Test fun incomingSmsIsSavedUnreadInTheSendersThread() {
        val before = System.currentTimeMillis()
        val uri = store.insertIncoming("+919811111111", "Reached home", sentAt = 1_700_000_000_000, subId = 2)
        assertNotNull(uri)
        val r = row(uri!!)
        assertEquals("+919811111111", r["address"])
        assertEquals("Reached home", r["body"])
        assertEquals(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), r["type"])
        assertEquals("0", r["read"])
        assertEquals("0", r["seen"])
        assertEquals("1700000000000", r["date_sent"])
        assertEquals("2", r["sub_id"])
        // Sorted by when it arrived on this phone, not the sender's clock (which can be hours off).
        assertTrue(r["date"]!!.toLong() >= before)

        val threadId = store.threadIdOf(uri)
        assertEquals(db.threadFor(listOf("+919811111111")), threadId)
        // A second message from the same sender joins the same conversation.
        val second = store.insertIncoming("+919811111111", "Dinner at 8", 1_700_000_100_000, null)!!
        assertEquals(threadId, store.threadIdOf(second))
        assertEquals("-1", row(second)["sub_id"])
    }

    @Test fun threadIdOfAMissingRowIsNull() {
        assertEquals(null, store.threadIdOf(ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, 999)))
    }

    // --- Outgoing and send status ---

    @Test fun outgoingSmsWaitsInTheOutboxThenMovesToSent() {
        val uri = store.insertOutgoing("+919822222222", "On my way", subId = 1)!!
        row(uri).let {
            assertEquals(Telephony.Sms.MESSAGE_TYPE_OUTBOX.toString(), it["type"])
            assertEquals(Telephony.Sms.STATUS_PENDING.toString(), it["status"])
            assertEquals("1", it["read"])
            assertEquals("1", it["sub_id"])
        }
        store.markSent(uri)
        assertEquals(Telephony.Sms.MESSAGE_TYPE_SENT.toString(), row(uri)["type"])
        store.markDelivered(uri, delivered = true)
        assertEquals(Telephony.Sms.STATUS_COMPLETE.toString(), row(uri)["status"])
    }

    @Test fun aLateOkForOnePartDoesNotHideAFailedPart() {
        val uri = store.insertOutgoing("+919822222222", "A long message in two parts", null)!!
        store.markFailed(uri) // part 1 failed
        store.markSent(uri)   // part 2's OK arrives afterwards
        assertEquals(Telephony.Sms.MESSAGE_TYPE_FAILED.toString(), row(uri)["type"])
    }

    @Test fun failedDeliveryIsRecorded() {
        val uri = store.insertOutgoing("+919822222222", "Hello", null)!!
        store.markSent(uri)
        store.markDelivered(uri, delivered = false)
        assertEquals(Telephony.Sms.STATUS_FAILED.toString(), row(uri)["status"])
        assertEquals(Telephony.Sms.MESSAGE_TYPE_SENT.toString(), row(uri)["type"])
    }

    // --- Reading ---

    @Test fun messagesMergesSmsAndMmsOldestFirst() {
        val friend = "+919833333333"
        sms(friend, "First", 1_000_000)
        sms(friend, "Third", 3_000_000, type = Telephony.Sms.MESSAGE_TYPE_SENT)
        MmsStore(context).insert(
            box = Telephony.Mms.MESSAGE_BOX_INBOX, from = friend, to = emptyList(),
            parts = listOf(
                MmsPart("text/plain", "Second, with a photo".toByteArray(), Charsets.UTF8),
                MmsPart("image/jpeg", byteArrayOf(1, 2, 3), name = "p.jpg"),
            ),
            participants = setOf(friend), dateMillis = 2_000_000,
        )
        val threadId = db.threadFor(listOf(friend))
        val list = store.messages(threadId)
        assertEquals(listOf("First", "Second, with a photo", "Third"), list.map { it.body })
        val mms = list[1]
        assertTrue(mms.isMms)
        assertTrue(mms.isIncoming)
        assertEquals(friend, mms.address)
        assertEquals(listOf("image/jpeg"), mms.attachments.map { it.contentType })
        assertEquals("m${mms.id}", mms.key)
        assertFalse(list[2].isIncoming)
    }

    @Test fun messagesOfAnotherThreadAreNotMixedIn() {
        sms("+919811111111", "Mine", 1_000)
        sms("+919822222222", "Not mine", 2_000)
        assertEquals(listOf("Mine"), store.messages(db.threadFor(listOf("+919811111111"))).map { it.body })
    }

    @Test fun mmsBoxesMapToSmsTypes() {
        val mms = MmsStore(context)
        val to = listOf("+919844444444")
        fun insert(box: Int, date: Long) = mms.insert(box, null, to, listOf(MmsPart("text/plain", "box $box".toByteArray(), Charsets.UTF8)), to.toSet(), dateMillis = date)!!
        insert(Telephony.Mms.MESSAGE_BOX_OUTBOX, 1_000)
        insert(MmsStore.BOX_FAILED, 2_000)
        insert(Telephony.Mms.MESSAGE_BOX_SENT, 3_000)
        val types = store.messages(db.threadFor(to)).map { it.type }
        assertEquals(listOf(Telephony.Sms.MESSAGE_TYPE_OUTBOX, Telephony.Sms.MESSAGE_TYPE_FAILED, Telephony.Sms.MESSAGE_TYPE_SENT), types)
        // Our own MMS have no sender address; only incoming ones look it up.
        assertTrue(store.messages(db.threadFor(to)).all { it.address.isEmpty() })
    }

    @Test fun starredMessagesOnlyReturnsStarsThatStillMatch() {
        val a = sms("+919811111111", "Keep this", 1_000)
        val b = sms("+919811111111", "And this", 2_000)
        val ida = ContentUris.parseId(a)
        val idb = ContentUris.parseId(b)
        // The second key has a stale date: its row was replaced by another message with the same id.
        val starred = store.starredMessages(setOf("s$ida@1000", "s$idb@9999", "m77@1000", "junk"))
        assertEquals(listOf("Keep this"), starred.map { it.body })
        assertTrue(store.starredMessages(emptySet()).isEmpty())
    }

    @Test fun groupAddressesShareOneThreadAndReadBackJoined() {
        val thread = store.threadIdFor("+919811111111, +919822222222")
        assertEquals(thread, store.threadIdFor("+919822222222; +919811111111"))
        assertEquals("+919811111111, +919822222222", store.addressOf(thread))
        // A thread the thread table doesn't know falls back to its messages' sender.
        val uri = sms("AX-HDFCBK", "Hello", 1_000)
        val other = ContentUris.parseId(uri).let { db.rows("sms", "_id = $it").single()["thread_id"]!!.toLong() }
        db.db.delete("threads", "_id = $other", null)
        assertEquals("AX-HDFCBK", store.addressOf(other))
    }

    // --- Read state ---

    @Test fun markThreadReadOnlyTouchesThatThread() {
        val mine = "+919811111111"
        sms(mine, "one", 1_000, read = 0)
        sms(mine, "two", 2_000, read = 0)
        sms("+919899999999", "other chat", 3_000, read = 0)
        MmsStore(context).insert(
            Telephony.Mms.MESSAGE_BOX_INBOX, mine, emptyList(),
            listOf(MmsPart("text/plain", "photo".toByteArray(), Charsets.UTF8)), setOf(mine), dateMillis = 4_000,
        )
        val thread = db.threadFor(listOf(mine))
        store.markThreadRead(thread)
        assertEquals(0, db.count("sms", "thread_id = $thread AND (read = 0 OR seen = 0)"))
        assertEquals(0, db.count("pdu", "thread_id = $thread AND read = 0"))
        assertEquals(1, db.count("sms", "read = 0"))
    }

    @Test fun markThreadReadKeepsTheIndexInStepSoTheNextSyncIsCheap() {
        val mine = "+919811111111"
        sms(mine, "one", 1_000, read = 0)
        sms(mine, "two", 2_000, read = 0)
        sms("+919899999999", "other chat", 3_000, read = 0)
        val thread = db.threadFor(listOf(mine))
        store.conversations()
        val index = SandeshIndex.get(context)
        val rebuilds = index.fullRebuilds

        store.markThreadRead(thread)

        assertEquals(0, index.conversations().first { it.threadId == thread }.unread)
        // The phone and the index now agree on the unread counts, so syncing finds nothing to redo.
        store.conversations()
        assertEquals(rebuilds, index.fullRebuilds)
        assertEquals(1, index.conversations().sumOf { it.unread })
    }

    @Test fun aFailedPhoneWriteLeavesTheIndexUnread() {
        val mine = "+919811111111"
        sms(mine, "one", 1_000, read = 0)
        val thread = db.threadFor(listOf(mine))
        store.conversations()
        val index = SandeshIndex.get(context)

        val failed = runCatching { index.markThreadRead(thread) { error("SMS store refused the write") } }

        assertTrue(failed.isFailure)
        assertEquals(1, index.conversations().first { it.threadId == thread }.unread)
    }

    // --- Deleting ---

    @Test fun deleteMessagesRemovesExactlyThoseSmsAndMms() {
        val friend = "+919811111111"
        val keep = sms(friend, "keep", 1_000)
        sms(friend, "delete me", 2_000)
        val mmsStore = MmsStore(context)
        val mmsUri = mmsStore.insert(
            Telephony.Mms.MESSAGE_BOX_INBOX, friend, emptyList(),
            listOf(MmsPart("text/plain", "delete me too".toByteArray(), Charsets.UTF8), MmsPart("image/png", byteArrayOf(9), name = "x.png")),
            setOf(friend), dateMillis = 3_000,
        )!!
        val thread = db.threadFor(listOf(friend))
        val doomed = store.messages(thread).filter { it.body.startsWith("delete") }
        assertEquals(2, doomed.size)

        store.deleteMessages(doomed)
        assertEquals(listOf("keep"), store.messages(thread).map { it.body })
        assertEquals(ContentUris.parseId(keep).toString(), db.rows("sms").single()["_id"])
        // The MMS's parts and addresses go with it; nothing is left orphaned.
        assertEquals(0, db.count("part", "mid = ${ContentUris.parseId(mmsUri)}"))
        assertEquals(0, db.count("addr", "msg_id = ${ContentUris.parseId(mmsUri)}"))
    }

    @Test fun deletingMoreThanOneBatchDeletesThemAll() {
        repeat(450) { sms("AX-SWIGGY", "Offer $it", 1_000L + it) }
        sms("+919811111111", "not this", 10_000)
        store.deleteMessages(store.allSms().filter { it.address == "AX-SWIGGY" })
        assertEquals(listOf("not this"), db.rows("sms").map { it["body"] })
    }

    @Test fun deleteThreadRemovesItsSmsAndMmsOnly() {
        val a = "+919811111111"
        sms(a, "sms", 1_000)
        MmsStore(context).insert(Telephony.Mms.MESSAGE_BOX_INBOX, a, emptyList(), listOf(MmsPart("text/plain", "mms".toByteArray(), Charsets.UTF8)), setOf(a), dateMillis = 2_000)
        sms("+919822222222", "other", 3_000)
        store.deleteThread(db.threadFor(listOf(a)))
        assertEquals(listOf("other"), db.rows("sms").map { it["body"] })
        assertEquals(0, db.count("pdu"))
        assertEquals(0, db.count("part"))
    }

    // --- OTP clean-up ---

    @Test fun otpCleanupDeletesOnlyOldServiceCodes() {
        val day = 24 * 60 * 60 * 1000L
        val now = 1_700_000_000_000L
        val cutoff = now - day
        sms("AX-HDFCBK", "482913 is your OTP for login. Do not share it with anyone.", cutoff - 1)   // old code: goes
        sms("JD-AMAZON", "123456 is your Amazon OTP. Do not share it.", cutoff + 1)                // new code: stays
        sms("+919811111111", "My OTP is 4582, can you read it out?", cutoff - day)                 // from a person: stays
        sms("AX-HDFCBK", "Rs.500 debited from A/c XX1234 on 01-12-25. Not you? Call 1800.", cutoff - day) // bank alert: stays
        sms("AX-HDFCBK", "Your OTP is 777777", cutoff - day, type = Telephony.Sms.MESSAGE_TYPE_SENT) // not received: stays

        val deleted = store.deleteOtpsOlderThan(cutoff)
        assertEquals(1, deleted)
        assertEquals(0, db.count("sms", "body LIKE '482913%'"))
        assertEquals(4, db.count("sms"))
    }

    @Test fun otpCleanupNeverDeletesASenderTheUserMovedToOtps() {
        // The user filed a shop under OTPs; its offers look nothing like codes and must survive.
        SavedOverrides.move(context, listOf("VM-MYSHOP" to Category.PROMOTIONS), Category.OTP)
        sms("VM-MYSHOP", "Flat 50% off this weekend at MyShop", 1_000)
        assertEquals(0, store.deleteOtpsOlderThan(10_000))
        assertEquals(1, db.count("sms"))
    }

    // --- Index-backed reads see what was saved ---

    @Test fun conversationsReflectNewAndDeletedMessages() {
        store.insertIncoming("+919811111111", "Hi there", 1_000, null)
        store.insertIncoming("AX-HDFCBK", "482913 is your OTP for login. Do not share it.", 2_000, null)
        val first = store.conversations()
        assertEquals(2, first.size)
        assertEquals(setOf(Category.PERSONAL, Category.OTP), first.map { it.category }.toSet())
        assertTrue(first.all { it.unread == 1 })

        val otpThread = first.single { it.category == Category.OTP }.threadId
        store.markThreadRead(otpThread)
        store.deleteThread(first.single { it.category == Category.PERSONAL }.threadId)
        val after = store.conversations(forceFullSync = true)
        assertEquals(listOf(otpThread), after.map { it.threadId })
        assertEquals(0, after.single().unread)
        assertEquals("482913", after.single().otp)
    }

    @Test fun searchFindsSmsAndMmsText() {
        val a = "+919811111111"
        store.insertIncoming(a, "The wifi password is sunflower", 1_000, null)
        MmsStore(context).insert(Telephony.Mms.MESSAGE_BOX_INBOX, a, emptyList(), listOf(MmsPart("text/plain", "sunflower field photo".toByteArray(), Charsets.UTF8)), setOf(a), dateMillis = 2_000)
        store.insertIncoming(a, "Unrelated", 3_000, null)
        val hits = store.searchMessages("sunflower")
        assertEquals(setOf("The wifi password is sunflower", "sunflower field photo"), hits.map { it.body }.toSet())
    }

    @Test fun likePatternMatchesLiterally() {
        assertEquals("%50\\%\\_off\\\\%", likePattern("50%_off\\"))
        assertEquals(listOf("98111 11111", "+91 98222 22222", "x"), splitRecipients(" 98111 11111, +91 98222 22222;;x ,"))
    }
}

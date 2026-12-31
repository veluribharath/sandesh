package app.sandesh.sms

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.Telephony
import android.telephony.SmsManager
import app.sandesh.core.mms.Charsets
import app.sandesh.core.mms.MmsPart
import app.sandesh.core.mms.PduParser
import app.sandesh.data.MmsStore
import app.sandesh.notify.VisibleChat
import app.sandesh.testing.FakeBlockedNumbersProvider
import app.sandesh.testing.FakeTelephonyProvider
import app.sandesh.testing.GsmPdu
import app.sandesh.testing.MmsPdus
import app.sandesh.testing.RecordingSmsManager
import app.sandesh.testing.receive
import app.sandesh.testing.resetAppSingletons
import app.sandesh.testing.smsDeliverIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSubscriptionManager
import java.io.File

/**
 * What happens when Android hands Sandesh an incoming SMS or MMS, and when the radio reports on
 * an MMS we sent. Each message must be saved exactly once, in the right conversation, and the
 * person told about it, while blocked senders are dropped.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [RecordingSmsManager::class])
class ReceiversTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: FakeTelephonyProvider
    private val notifications get() = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    @Before fun setUp() {
        resetAppSingletons()
        RecordingSmsManager.clear()
        ShadowSubscriptionManager.setDefaultSmsSubscriptionId(-1)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = FakeTelephonyProvider.install()
        File(context.cacheDir, "mms").deleteRecursively()
    }

    @After fun tearDown() = db.shutdown()

    private val STATEMENT = "ICICI Bank Credit Card XX9876: Total amount due INR 4,200 is payable by 20th Dec. Ignore if paid."

    private fun title(i: Int = 0) = notifications[i].extras.getCharSequence("android.title").toString()

    // --- Incoming SMS ---

    @Test fun anIncomingSmsIsSavedAndNotified() {
        SmsDeliverReceiver().receive(context, smsDeliverIntent(GsmPdu.deliver("+919811111111", "Reached home safely"), subId = 1))
        val row = db.rows("sms").single()
        assertEquals("+919811111111", row["address"])
        assertEquals("Reached home safely", row["body"])
        assertEquals(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), row["type"])
        assertEquals("0", row["read"])
        assertEquals("1", row["sub_id"])
        // The sender's timestamp from the PDU is kept as date_sent.
        assertTrue(row["date_sent"]!!.toLong() > 1_700_000_000_000)
        assertEquals(db.threadFor(listOf("+919811111111")).toString(), row["thread_id"])
        assertEquals(1, notifications.size)
        assertEquals("Reached home safely", notifications[0].extras.getCharSequence("android.text").toString())
        assertEquals(app.sandesh.notify.Notifications.channelId(app.sandesh.core.Category.PERSONAL), notifications[0].channelId)
    }

    @Test fun aLongSmsInPartsIsSavedAsOneMessage() {
        val first = "Your parcel is out for delivery and will reach you between 2 and 5 pm today. Please keep the "
        val second = "exact amount ready for the cash on delivery order. Thank you for shopping with us."
        val parts = listOf(
            GsmPdu.deliver("+919822222222", first, concat = Triple(7, 2, 1)),
            GsmPdu.deliver("+919822222222", second, concat = Triple(7, 2, 2)),
        )
        // Android reads each PDU as part n of 2 of message 7, with its own text intact.
        parts.forEachIndexed { i, pdu ->
            val sms = android.telephony.SmsMessage.createFromPdu(pdu, "3gpp")
            val wrapped = android.telephony.SmsMessage::class.java.getDeclaredField("mWrappedSmsMessage").apply { isAccessible = true }.get(sms)
            val header = wrapped.javaClass.getMethod("getUserDataHeader").invoke(wrapped)
            val concat = header.javaClass.getField("concatRef").get(header)
            fun field(n: String) = concat.javaClass.getField(n).getInt(concat)
            assertEquals(listOf(7, 2, i + 1), listOf(field("refNumber"), field("msgCount"), field("seqNumber")))
            assertEquals(if (i == 0) first else second, sms.displayMessageBody)
        }
        SmsDeliverReceiver().receive(context, smsDeliverIntent(*parts.toTypedArray()))
        assertEquals(first + second, db.rows("sms").single()["body"])
        assertEquals(1, notifications.size)
    }

    @Test fun anOtpFromABankIsFiledAsOtpWithItsCodeInTheTitle() {
        SmsDeliverReceiver().receive(context, smsDeliverIntent(GsmPdu.deliver("AX-HDFCBK", "482913 is your OTP for login. Do not share it with anyone.")))
        assertEquals("AX-HDFCBK", db.rows("sms").single()["address"])
        assertTrue(title(), title().startsWith("OTP 482913"))
        assertEquals("otp", notifications[0].channelId)
    }

    @Test fun aTextArrivingInTheChatOnScreenIsReadAndMakesNoNotification() {
        val friend = db.threadFor(listOf("+919811111111"))
        VisibleChat.shown(friend)
        SmsDeliverReceiver().receive(context, smsDeliverIntent(GsmPdu.deliver("+919811111111", "Are you there?")))
        assertEquals("1", db.rows("sms").single()["read"])
        assertTrue(notifications.isEmpty())

        // Someone else's text still alerts, and so does this chat's once it's off the screen.
        SmsDeliverReceiver().receive(context, smsDeliverIntent(GsmPdu.deliver("+919822222222", "Call me")))
        assertEquals(1, notifications.size)
        VisibleChat.hidden(friend)
        SmsDeliverReceiver().receive(context, smsDeliverIntent(GsmPdu.deliver("+919811111111", "Hello?")))
        assertEquals(2, notifications.size)
        assertEquals(2, db.count("sms", "read = 0"))
    }

    @Test fun aPhotoArrivingInTheChatOnScreenIsReadToo() {
        VisibleChat.shown(db.threadFor(listOf("+919811111111")))
        downloaded(MmsPdus.retrieveConf(from = "+919811111111", to = listOf("+919800000000"), parts = listOf(MmsPart("image/jpeg", photo))))
        assertEquals("1", db.rows("pdu").single()["read"])
        assertTrue(notifications.isEmpty())
    }

    @Test fun aBlockedSenderIsDroppedWithoutATrace() {
        FakeBlockedNumbersProvider.install("+919899999999")
        SmsDeliverReceiver().receive(context, smsDeliverIntent(GsmPdu.deliver("+919899999999", "Hello again")))
        assertEquals(0, db.count("sms"))
        assertTrue(notifications.isEmpty())
    }

    // --- A blocked business: one block for all its sender IDs, but never its codes or alerts ---

    private val advert = "Mega sale! Flat 50% off on gold loans. Apply now, T&C apply."
    private fun sms(from: String, text: String) = SmsDeliverReceiver().receive(context, smsDeliverIntent(GsmPdu.deliver(from, text)))
    private fun chat(address: String) = app.sandesh.data.MessageStore(context).conversations().single { it.address == address }

    @Test fun aBlockedBusinessIsSilentUnderEverySenderId() {
        val phoneList = FakeBlockedNumbersProvider.install()
        assertTrue(app.sandesh.data.Blocking.block(context, "AD-HDFCBK"))
        assertTrue("the phone's list would drop OTPs too", phoneList.blocked.isEmpty())
        sms("AD-HDFCBK", advert)
        sms("VM-HDFCBK", advert)
        assertTrue(notifications.isEmpty())
        // Not lost: both wait in Spam.
        assertEquals(app.sandesh.data.SpamFilter.BLOCKED_REASON, chat("AD-HDFCBK").spamReason)
        assertEquals(app.sandesh.data.SpamFilter.BLOCKED_REASON, chat("VM-HDFCBK").spamReason)
        sms("VM-ICICIB", advert)
        assertEquals("another business is untouched", 1, notifications.size)
    }

    @Test fun blockingABusinessClearsAllItsOldBlocksAndNobodyElses() {
        val phoneList = FakeBlockedNumbersProvider.install("AD-HDFCBK", "VM-HDFCBK", "+919899999999", "VM-ICICIB")
        assertTrue(app.sandesh.data.Blocking.block(context, "AX-HDFCBK"))
        assertEquals(setOf("+919899999999", "VM-ICICIB"), phoneList.blocked)
    }

    @Test fun anAlertKeepsABlockedChatInTheInboxAndACodeOnlyBriefly() {
        app.sandesh.data.Blocking.block(context, "AD-HDFCBK")
        sms("AD-HDFCBK", "482913 is your OTP for login. Do not share it with anyone.")
        sms("AD-HDFCBK", advert)
        assertFalse("the code is still wanted", chat("AD-HDFCBK").isSpam)
        sms("AD-HDFCBK", advert)
        assertTrue(chat("AD-HDFCBK").isSpam)
        sms("VM-HDFCBK", "Rs.2000 debited from A/c XX1234 on 05-12-26 to SWIGGY.")
        repeat(3) { sms("VM-HDFCBK", advert) }
        assertFalse(chat("VM-HDFCBK").isSpam)
    }

    @Test fun aGroupIsNeverABlockedBusiness() {
        app.sandesh.data.Blocking.block(context, "AD-HDFCBK")
        val spam = app.sandesh.data.SpamFilter.get(context)
        assertTrue(spam.isBlocked("VM-HDFCBK"))
        assertFalse(spam.isBlocked("AD-HDFCBK, VM-HDFCBK"))
        spam.report(listOf("AD-HDFCBK"))
        assertTrue("moved, not in both", !spam.isBlocked("AD-HDFCBK") && spam.unblock("AD-HDFCBK").isEmpty())
    }

    @Test fun aBlockedBanksCodesAndAlertsStillArrive() {
        app.sandesh.data.Blocking.block(context, "AD-HDFCBK")
        sms("AD-HDFCBK", "482913 is your OTP for login. Do not share it with anyone.")
        assertTrue(title(), title().startsWith("OTP 482913"))
        sms("VM-HDFCBK", "Rs.2000 debited from A/c XX1234 on 05-12-26 to SWIGGY.")
        assertEquals(2, notifications.size)
        assertFalse(chat("AD-HDFCBK").isSpam)
        assertFalse(chat("VM-HDFCBK").isSpam)
    }

    /** The next advert must not carry the alert before it off to Spam, and is itself silent. */
    @Test fun anAdvertAfterAnAlertStaysSilentAndDoesNotHideTheAlert() {
        app.sandesh.data.Blocking.block(context, "AD-HDFCBK")
        sms("VM-HDFCBK", "Rs.2000 debited from A/c XX1234 on 05-12-26 to SWIGGY.")
        val alert = notifications.single().extras.getCharSequence("android.text").toString()
        sms("VM-HDFCBK", advert)
        assertEquals(alert, notifications.single().extras.getCharSequence("android.text").toString())
        assertFalse(chat("VM-HDFCBK").isSpam)
    }

    @Test fun unblockingFromAnySenderIdBringsTheBusinessBack() {
        // Blocked before this version, on the phone's list, under one ID.
        val phoneList = FakeBlockedNumbersProvider.install("AD-HDFCBK", "+919899999999")
        app.sandesh.data.Blocking.block(context, "VM-HDFCBK")
        assertEquals(setOf("+919899999999"), phoneList.blocked)
        val filter = app.sandesh.data.SpamFilter.get(context)
        assertEquals(listOf("HDFCBK"), filter.blockedBusinesses)
        filter.unblock(app.sandesh.data.SpamFilter.addressOf("HDFCBK"))
        sms("AD-HDFCBK", advert)
        assertEquals(1, notifications.size)
        assertFalse(chat("AD-HDFCBK").isSpam)
    }

    @Test fun aBlockIsRememberedAndNotSpamUndoesIt() {
        app.sandesh.data.Blocking.block(context, "AD-HDFCBK")
        app.sandesh.data.SpamFilter.resetForTests() // the app restarts
        val filter = app.sandesh.data.SpamFilter.get(context)
        assertTrue(filter.isBlocked("JD-HDFCBK-S"))
        val before = filter.markNotSpam(listOf("VM-HDFCBK"))
        assertFalse(filter.isBlocked("AD-HDFCBK"))
        filter.restore(before)
        assertTrue(filter.isBlocked("AD-HDFCBK"))
    }

    @Test fun otherBroadcastsAreIgnored() {
        SmsDeliverReceiver().receive(context, Intent("android.provider.Telephony.SMS_RECEIVED"))
        SmsDeliverReceiver().receive(context, smsDeliverIntent())
        assertEquals(0, db.count("sms"))
    }

    // --- Incoming MMS: the push, then the download ---

    private fun wapPush(pdu: ByteArray) = Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION).putExtra("data", pdu)

    @Test fun anMmsPushStartsADownloadIntoOurCache() {
        MmsDeliverReceiver().receive(context, wapPush(MmsPdus.notificationInd("+919811111111", "http://mms.example/get?id=1")))
        val dl = RecordingSmsManager.downloads.single()
        assertEquals("http://mms.example/get?id=1", dl.location)
        val done = shadowOf(dl.downloaded!!).savedIntent
        assertEquals(MmsDownloadedReceiver.ACTION, done.action)
        assertEquals("+919811111111", done.getStringExtra(MmsDownloadedReceiver.EXTRA_FROM))
        val name = done.getStringExtra(MmsDownloadedReceiver.EXTRA_FILE)!!
        assertTrue(File(File(context.cacheDir, "mms"), name).exists())
    }

    @Test fun mmsFromABlockedSenderIsNotDownloaded() {
        FakeBlockedNumbersProvider.install("+919899999999")
        MmsDeliverReceiver().receive(context, wapPush(MmsPdus.notificationInd("+919899999999", "http://mms.example/get?id=2")))
        assertTrue(RecordingSmsManager.downloads.isEmpty())
    }

    @Test fun pushesThatArentNewMmsAreIgnored() {
        MmsDeliverReceiver().receive(context, wapPush(MmsPdus.sendConf(0x80)))              // not a notification
        MmsDeliverReceiver().receive(context, wapPush(MmsPdus.notificationInd("+919811111111", null))) // nowhere to fetch
        MmsDeliverReceiver().receive(context, wapPush(byteArrayOf(1, 2, 3)))                  // garbage
        MmsDeliverReceiver().receive(context, Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION))
        assertTrue(RecordingSmsManager.downloads.isEmpty())
    }

    @Test fun whenTheRadioCantDownloadThePersonIsTold() {
        RecordingSmsManager.refuse = true
        MmsDeliverReceiver().receive(context, wapPush(MmsPdus.notificationInd("+919811111111", "http://mms.example/get?id=3")))
        assertTrue(title(), title().startsWith("Couldn't download MMS"))
        assertTrue(File(context.cacheDir, "mms").listFiles().orEmpty().isEmpty())
    }

    private fun downloaded(pdu: ByteArray?, code: Int = Activity.RESULT_OK, from: String? = null): File {
        val file = MmsFiles.newFile(context, "dl-test.pdu")
        if (pdu != null) file.writeBytes(pdu) else file.createNewFile()
        MmsDownloadedReceiver().receive(
            context,
            Intent(MmsDownloadedReceiver.ACTION)
                .putExtra(MmsDownloadedReceiver.EXTRA_FILE, file.name)
                .putExtra(MmsDownloadedReceiver.EXTRA_SUB_ID, 2)
                .putExtra(MmsDownloadedReceiver.EXTRA_FROM, from),
            code,
        )
        return file
    }

    private val photo = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())

    @Test fun aDownloadedPhotoMmsIsSavedInTheSendersChatAndNotified() {
        val file = downloaded(
            MmsPdus.retrieveConf(
                from = "+919811111111", to = listOf("+919800000000"), subject = "Trip",
                parts = listOf(MmsPart("text/plain", "Look at this view".toByteArray(), Charsets.UTF8), MmsPart("image/jpeg", photo, name = "view.jpg")),
            ),
        )
        assertFalse("the download file is cleaned up", file.exists())
        val pdu = db.rows("pdu").single()
        assertEquals(Telephony.Mms.MESSAGE_BOX_INBOX.toString(), pdu["msg_box"])
        assertEquals("msg-123", pdu["m_id"])
        assertEquals("Trip", pdu["sub"])
        assertEquals("2", pdu["sub_id"])
        // One-to-one: filed under the sender alone, not under our own number too.
        assertEquals(db.threadFor(listOf("+919811111111")).toString(), pdu["thread_id"])
        val mms = MmsStore(context)
        val id = pdu["_id"]!!.toLong()
        assertEquals("+919811111111", mms.sender(id))
        assertEquals("Look at this view", mms.content(id).first)
        assertEquals(listOf("image/jpeg"), mms.content(id).second.map { it.contentType })
        assertEquals("Look at this view", notifications.single().extras.getCharSequence("android.text").toString())
    }

    @Test fun aGroupMmsIsFiledUnderEveryoneInIt() {
        downloaded(
            MmsPdus.retrieveConf(
                from = "+919811111111", to = listOf("+919822222222"), cc = listOf("+919833333333"),
                parts = listOf(MmsPart("image/jpeg", photo)),
            ),
        )
        val pdu = db.rows("pdu").single()
        assertEquals(db.threadFor(listOf("+919811111111", "+919822222222", "+919833333333")).toString(), pdu["thread_id"])
        // A photo with no words still says what came.
        assertEquals("📷 Photo", notifications.single().extras.getCharSequence("android.text").toString())
        // Group chats get no quick reply: replies are sent from the app.
        assertTrue(notifications.single().actions.none { it.title == "Reply" })
    }

    @Test fun ourOwnNumberIsLeftOutOfAGroup() {
        shadowOf(context).grantPermissions(Manifest.permission.READ_PHONE_STATE)
        shadowOf(context.getSystemService(android.telephony.SubscriptionManager::class.java)).setActiveSubscriptionInfos(
            ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(1).setNumber("+91 98000 00000").buildSubscriptionInfo(),
        )
        downloaded(
            MmsPdus.retrieveConf(
                from = "+919811111111", to = listOf("+919800000000", "+919822222222"),
                parts = listOf(MmsPart("text/plain", "Who's in?".toByteArray(), Charsets.UTF8)),
            ),
        )
        // Same thread as the group we'd send to, so replies don't split into a second chat.
        assertEquals(db.threadFor(listOf("+919811111111", "+919822222222")).toString(), db.rows("pdu").single()["thread_id"])
    }

    @Test fun aFailedOrBrokenDownloadSavesNothingAndSaysSo() {
        val nm = context.getSystemService(NotificationManager::class.java)
        fun check(case: String, file: File) {
            assertEquals(case, 0, db.count("pdu"))
            assertFalse(case, file.exists())
            assertTrue(case, notifications.single().extras.getCharSequence("android.title").toString().startsWith("Couldn't download MMS"))
            nm.cancelAll()
        }
        check("radio error", downloaded(MmsPdus.retrieveConf("+919811111111", emptyList(), listOf(MmsPart("text/plain", "x".toByteArray()))), code = SmsManager.MMS_ERROR_IO_ERROR, from = "+919811111111"))
        check("empty file", downloaded(null, from = "+919811111111"))
        check("unreadable", downloaded(byteArrayOf(0x8C.toByte(), 0x84.toByte(), 0x84.toByte(), 0xFF.toByte())))
        // Bigger than any real MMS: refused before it is read into memory.
        val huge = MmsFiles.newFile(context, "dl-huge.pdu").apply { java.io.RandomAccessFile(this, "rw").use { it.setLength(10L * 1024 * 1024 + 1) } }
        MmsDownloadedReceiver().receive(context, Intent(MmsDownloadedReceiver.ACTION).putExtra(MmsDownloadedReceiver.EXTRA_FILE, huge.name), Activity.RESULT_OK)
        check("too big", huge)
        // Nobody to file it under: no sender, and the only recipient is us.
        shadowOf(context).grantPermissions(Manifest.permission.READ_PHONE_STATE)
        shadowOf(context.getSystemService(android.telephony.SubscriptionManager::class.java)).setActiveSubscriptionInfos(
            ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(1).setNumber("+919800000000").buildSubscriptionInfo(),
        )
        check("no one to file under", downloaded(MmsPdus.retrieveConf(null, listOf("+919800000000"), listOf(MmsPart("text/plain", "x".toByteArray(), Charsets.UTF8)))))
    }

    @Test fun aCardStatementSmsAsksForABillCheck() {
        val jobs = context.getSystemService(android.app.job.JobScheduler::class.java)
        SmsDeliverReceiver().receive(context, smsDeliverIntent(GsmPdu.deliver("+919811111111", "Hi")))
        assertEquals(listOf(0), jobs.allPendingJobs.map { it.extras.getInt("check_bills", -1) })
        SmsDeliverReceiver().receive(context, smsDeliverIntent(GsmPdu.deliver("AX-HDFCBK", STATEMENT)))
        assertEquals(listOf(1), jobs.allPendingJobs.map { it.extras.getInt("check_bills", -1) })
    }

    @Test fun aDownloadedMmsFromABlockedSenderIsDropped() {
        FakeBlockedNumbersProvider.install("+919899999999")
        val file = downloaded(MmsPdus.retrieveConf("+919899999999", emptyList(), listOf(MmsPart("text/plain", "hi".toByteArray(), Charsets.UTF8))))
        assertEquals(0, db.count("pdu"))
        assertTrue(notifications.isEmpty())
        assertFalse(file.exists())
    }

    /** A blocked business's MMS is kept, like its texts: silent in Spam, unless it's an alert. */
    @Test fun aBlockedBusinesssMmsIsSilentUnlessItIsAnAlert() {
        app.sandesh.data.Blocking.block(context, "AD-HDFCBK")
        fun mms(text: String) = downloaded(MmsPdus.retrieveConf("VM-HDFCBK", emptyList(), listOf(MmsPart("text/plain", text.toByteArray(), Charsets.UTF8))))
        mms(advert)
        assertEquals(1, db.count("pdu"))
        assertTrue(notifications.isEmpty())
        assertEquals(app.sandesh.data.SpamFilter.BLOCKED_REASON, chat("VM-HDFCBK").spamReason)
        mms("Rs.2000 debited from A/c XX1234 on 05-12-26 to SWIGGY.")
        assertEquals(1, notifications.size)
        assertFalse(chat("VM-HDFCBK").isSpam)
    }

    @Test fun aDownloadNamingAFileOutsideOurFolderIsRefused() {
        MmsDownloadedReceiver().receive(context, Intent(MmsDownloadedReceiver.ACTION).putExtra(MmsDownloadedReceiver.EXTRA_FILE, ".."), Activity.RESULT_OK)
        assertEquals(0, db.count("pdu"))
        assertTrue(notifications.isEmpty())
    }

    // --- Sending MMS ---

    @Test fun aGroupMessageIsSavedEncodedAndHandedToTheRadio() {
        val to = listOf("+919811111111", "+919822222222")
        MmsSender.send(context, to, "Dinner at 8?", image = null, subId = 1)
        val pdu = db.rows("pdu").single()
        assertEquals(Telephony.Mms.MESSAGE_BOX_OUTBOX.toString(), pdu["msg_box"])
        assertEquals(db.threadFor(to).toString(), pdu["thread_id"])
        val sent = RecordingSmsManager.mms.single()
        assertEquals(1, sent.subId)
        val sentIntent = shadowOf(sent.sent!!).savedIntent
        assertEquals(Uri.parse("content://mms/${pdu["_id"]}"), sentIntent.data)
        // What goes to the carrier is a proper m-send-req for both people with the text.
        val file = MmsFiles.safeFile(context, sentIntent.getStringExtra(MmsSentReceiver.EXTRA_FILE))!!
        val parsed = PduParser.parse(file.readBytes())
        assertEquals(to, parsed.headers.to)
        assertEquals("Dinner at 8?", parsed.text)
    }

    @Test fun aPhotoIsShrunkToFitTheCarriersLimit() {
        val big = Bitmap.createBitmap(2400, 1800, Bitmap.Config.ARGB_8888).apply {
            // Noise doesn't compress well, so this photo starts far above the limit.
            val rnd = java.util.Random(1)
            for (y in 0 until height step 2) for (x in 0 until width step 2) setPixel(x, y, Color.rgb(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256)))
        }
        val file = File(context.cacheDir, "big.jpg")
        file.outputStream().use { big.compress(Bitmap.CompressFormat.JPEG, 100, it) }
        assertTrue(file.length() > 280 * 1024)

        MmsSender.send(context, listOf("+919811111111"), "", image = Uri.fromFile(file))
        val id = db.rows("pdu").single()["_id"]!!.toLong()
        val image = MmsStore(context).content(id).second.single()
        assertEquals("image/jpeg", image.contentType)
        val bytes = context.contentResolver.openInputStream(image.uri)!!.use { it.readBytes() }
        assertTrue("photo is ${bytes.size} bytes", bytes.size <= 280 * 1024)
        assertEquals(1, RecordingSmsManager.mms.size)
    }

    @Test fun aPhotoThatCantBeReadSendsNothing() {
        MmsSender.send(context, listOf("+919811111111"), "See photo", image = Uri.fromFile(File(context.cacheDir, "missing.jpg")))
        assertEquals("never the words without the photo", 0, db.count("pdu"))
        assertTrue(RecordingSmsManager.mms.isEmpty())
    }

    @Test fun nothingToSendSendsNothing() {
        MmsSender.send(context, emptyList(), "Hello", null)
        MmsSender.send(context, listOf("+919811111111"), "  ", null)
        assertEquals(0, db.count("pdu"))
    }

    @Test fun aRadioThatRefusesAnMmsMarksItFailed() {
        RecordingSmsManager.refuse = true
        MmsSender.send(context, listOf("+919811111111"), "Hello", null)
        assertEquals(MmsStore.BOX_FAILED.toString(), db.rows("pdu").single()["msg_box"])
        assertTrue(File(context.cacheDir, "mms").listFiles().orEmpty().isEmpty())
    }

    @Test fun aFailedPhotoMessageIsSentAgainWithItsWordsAndPhoto() {
        val photo = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 10, 20, 30, 0xFF.toByte(), 0xD9.toByte())
        val to = listOf("+919811111111", "+919822222222")
        MmsStore(context).insert(
            MmsStore.BOX_FAILED, null, to,
            listOf(MmsPart("text/plain", "Look".toByteArray(), Charsets.UTF8), MmsPart("image/jpeg", photo, name = "photo.jpg", contentId = "photo")),
            to.toSet(),
        )
        val store = app.sandesh.data.MessageStore(context)
        val failed = store.messages(db.threadFor(to)).single()
        assertTrue(failed.isFailed)

        repeat(2) { MmsSender.resend(context, to, failed) } // the second is a double tap

        val now = store.messages(db.threadFor(to)).single()
        assertEquals(Telephony.Sms.MESSAGE_TYPE_OUTBOX, now.type)
        assertEquals("Look", now.body)
        assertTrue(photo.contentEquals(context.contentResolver.openInputStream(now.attachments.single().uri)!!.use { it.readBytes() }))
        assertEquals(to, db.rows("addr", "type = 151").map { it["address"] })
        assertEquals(1, RecordingSmsManager.mms.size)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("no error while the first tap is sending it", null, org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    @Test fun aPhotoThatCannotBeReadKeepsTheFailedMessage() {
        val to = listOf("+919811111111")
        MmsStore(context).insert(
            MmsStore.BOX_FAILED, null, to,
            listOf(MmsPart("text/plain", "Look".toByteArray(), Charsets.UTF8), MmsPart("image/jpeg", byteArrayOf(1, 2, 3), name = "photo.jpg", contentId = "photo")),
            to.toSet(),
        )
        val store = app.sandesh.data.MessageStore(context)
        val failed = store.messages(db.threadFor(to)).single()
        val gone = failed.copy(attachments = failed.attachments.map { it.copy(uri = android.net.Uri.parse("content://mms/part/99999")) })
        MmsSender.resend(context, to, gone)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("Couldn't read that photo to send it again", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        assertTrue(store.messages(db.threadFor(to)).single().isFailed)
        assertTrue(RecordingSmsManager.mms.isEmpty())
    }

    // --- The carrier's answer to an MMS we sent ---

    private fun sentMms(code: Int, conf: ByteArray?): String? {
        val to = listOf("+919811111111")
        val row = MmsStore(context).insert(Telephony.Mms.MESSAGE_BOX_OUTBOX, null, to, listOf(MmsPart("text/plain", "x".toByteArray(), Charsets.UTF8)), to.toSet())!!
        val file = MmsFiles.newFile(context, "send-x.pdu").apply { writeBytes(byteArrayOf(1)) }
        MmsSentReceiver().receive(
            context,
            Intent(MmsSentReceiver.ACTION, row).putExtra(MmsSentReceiver.EXTRA_FILE, file.name)
                .apply { conf?.let { putExtra(SmsManager.EXTRA_MMS_DATA, it) } },
            code,
        )
        assertFalse(file.exists())
        return db.rows("pdu", "_id = ${row.lastPathSegment}").single()["msg_box"]
    }

    @Test fun mmsSendResultsAreRecorded() {
        val sent = Telephony.Mms.MESSAGE_BOX_SENT.toString()
        val failed = MmsStore.BOX_FAILED.toString()
        assertEquals(sent, sentMms(Activity.RESULT_OK, MmsPdus.sendConf(0x80)))
        assertEquals(sent, sentMms(Activity.RESULT_OK, null))
        // HTTP worked but the carrier refused it (e.g. too big): that's a failure.
        assertEquals(failed, sentMms(Activity.RESULT_OK, MmsPdus.sendConf(0xE3)))
        assertEquals(failed, sentMms(SmsManager.MMS_ERROR_HTTP_FAILURE, null))
    }

    // --- Helpers ---

    @Test fun mmsFilesStayInsideTheirFolder() {
        val root = File(context.cacheDir, "mms").canonicalFile
        assertEquals(root, MmsFiles.safeFile(context, "../../shared_prefs/settings.xml")!!.parentFile)
        assertEquals(File(root, "a.pdu"), MmsFiles.safeFile(context, "a.pdu"))
        assertNull(MmsFiles.safeFile(context, ".."))
        assertNull(MmsFiles.safeFile(context, ""))
        assertNull(MmsFiles.safeFile(context, null))
    }

    @Test fun oldLeftoverMmsFilesArePruned() {
        val old = MmsFiles.newFile(context, "old.pdu").apply { writeBytes(byteArrayOf(1)); setLastModified(System.currentTimeMillis() - 2 * 24 * 3600_000L) }
        val fresh = MmsFiles.newFile(context, "fresh.pdu").apply { writeBytes(byteArrayOf(1)) }
        MmsFiles.pruneOld(context)
        assertFalse(old.exists())
        assertTrue(fresh.exists())
        assertNotNull(MmsFiles.uriFor(context, fresh))
    }

    @Test fun ownNumbersMatchOnTheLastTenDigits() {
        assertTrue(OwnNumbers.isMine("+91 98765 43210", listOf("9876543210")))
        assertTrue(OwnNumbers.isMine("09876543210", listOf("+919876543210")))
        assertFalse(OwnNumbers.isMine("+919876543211", listOf("9876543210")))
        assertFalse("too short to tell", OwnNumbers.isMine("12345", listOf("12345")))
        // Without phone-state permission our numbers are unknown, never guessed.
        assertTrue(OwnNumbers.get(context).isEmpty())
    }

    @Test fun simChoiceFromTheIntent() {
        assertEquals(3, subscriptionFrom(Intent().putExtra("android.telephony.extra.SUBSCRIPTION_INDEX", 3)))
        assertEquals(1, subscriptionFrom(Intent().putExtra("subscription", 1)))
        assertNull(subscriptionFrom(Intent()))
    }
}

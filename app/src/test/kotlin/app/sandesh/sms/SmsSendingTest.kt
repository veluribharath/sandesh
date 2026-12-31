package app.sandesh.sms

import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.provider.Telephony
import android.telephony.SmsManager
import app.sandesh.data.MessageStore
import app.sandesh.settings.Prefs
import app.sandesh.testing.FakeTelephonyProvider
import app.sandesh.testing.GsmPdu
import app.sandesh.testing.RecordingSmsManager
import app.sandesh.testing.eventually
import app.sandesh.testing.receive
import app.sandesh.testing.resetAppSingletons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSubscriptionManager

/**
 * Sending an SMS: it goes in the outbox first, then the radio's answers move it to Sent or
 * Failed and tick it delivered. A message must never look sent when it wasn't.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [RecordingSmsManager::class])
class SmsSendingTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: FakeTelephonyProvider

    @Before fun setUp() {
        resetAppSingletons()
        RecordingSmsManager.clear()
        ShadowSubscriptionManager.setDefaultSmsSubscriptionId(-1)
        db = FakeTelephonyProvider.install()
    }

    @After fun tearDown() = db.shutdown()

    private fun onlyRow() = db.rows("sms").single()

    @Test fun sendSavesToOutboxAndHandsItToTheRadio() {
        SmsSender.send(context, "+919811111111", "On my way", subId = 2)
        val row = onlyRow()
        assertEquals(Telephony.Sms.MESSAGE_TYPE_OUTBOX.toString(), row["type"])
        assertEquals("On my way", row["body"])
        assertEquals("2", row["sub_id"])
        val sent = RecordingSmsManager.texts.single()
        assertEquals("+919811111111", sent.to)
        assertEquals(listOf("On my way"), sent.parts)
        assertEquals(2, sent.subId)
        // The radio's answer comes back to SendStatusReceiver, pointing at this row.
        val sentIntent = shadowOf(sent.sent.single()).savedIntent
        assertEquals(SendStatusReceiver.ACTION_SENT, sentIntent.action)
        assertEquals(ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, row["_id"]!!.toLong()), sentIntent.data)
        assertEquals(SendStatusReceiver.ACTION_DELIVERED, shadowOf(sent.delivered.single()!!).savedIntent.action)
    }

    @Test fun aLongTextGoesInPartsWithOneDeliveryReport() {
        val text = (1..40).joinToString(" ") { "word$it" } // ~300 characters: 2 or more SMS
        SmsSender.send(context, "+919811111111", text)
        val sent = RecordingSmsManager.texts.single()
        assertTrue("split into parts", sent.parts.size >= 2)
        assertEquals(text, sent.parts.joinToString(""))
        assertEquals(sent.parts.size, sent.sent.size)
        // Only the last part asks for a delivery report, so one message gets one tick.
        assertEquals(sent.parts.size - 1, sent.delivered.count { it == null })
        assertTrue(sent.delivered.last() != null)
        // Each part's "sent" answer is its own PendingIntent, so one can't overwrite another.
        assertEquals(sent.sent.size, sent.sent.map { shadowOf(it).requestCode }.toSet().size)
        assertEquals(1, db.count("sms"))
    }

    @Test fun usesThePhonesDefaultSimWhenNoneIsChosen() {
        ShadowSubscriptionManager.setDefaultSmsSubscriptionId(3)
        SmsSender.send(context, "+919811111111", "Hi")
        assertEquals(3, RecordingSmsManager.texts.single().subId)
        assertEquals("3", onlyRow()["sub_id"])
    }

    @Test fun blankTextOrAddressSendsNothing() {
        SmsSender.send(context, "+919811111111", "   ")
        SmsSender.send(context, "", "Hello")
        assertEquals(0, db.count("sms"))
        assertTrue(RecordingSmsManager.texts.isEmpty())
    }

    @Test fun aRadioThatRefusesMarksTheMessageFailed() {
        RecordingSmsManager.refuse = true
        SmsSender.send(context, "+919811111111", "Hello")
        assertEquals(Telephony.Sms.MESSAGE_TYPE_FAILED.toString(), onlyRow()["type"])
    }

    @Test fun aFailureBeforeSendingAlsoMarksTheMessageFailed() {
        // The SMS service is down when the long text is split into parts; it never reaches the radio.
        RecordingSmsManager.refuseToSplit = true
        SmsSender.send(context, "+919811111111", "Hello")
        assertEquals("not stuck on sending", Telephony.Sms.MESSAGE_TYPE_FAILED.toString(), onlyRow()["type"])
        assertTrue(RecordingSmsManager.texts.isEmpty())
    }

    // --- Send again ---

    @Test fun sendingAgainReplacesTheFailedMessage() {
        RecordingSmsManager.refuse = true
        SmsSender.send(context, "+919811111111", "Hello")
        val old = onlyRow()["_id"]!!.toLong()
        RecordingSmsManager.refuse = false
        SmsSender.send(context, "+919811111111", "Hello", replaces = old)
        assertEquals(Telephony.Sms.MESSAGE_TYPE_OUTBOX.toString(), onlyRow()["type"])
        assertEquals("Hello", RecordingSmsManager.texts.single().parts.single())
        // A late "failed" from the first try must not mark the new one.
        status(SendStatusReceiver.ACTION_SENT, ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, old), SmsManager.RESULT_ERROR_NO_SERVICE)
        assertEquals(Telephony.Sms.MESSAGE_TYPE_OUTBOX.toString(), onlyRow()["type"])
    }

    @Test fun aSecondTapOnSendAgainSendsNothing() {
        RecordingSmsManager.refuse = true
        SmsSender.send(context, "+919811111111", "Hello")
        val old = onlyRow()["_id"]!!.toLong()
        RecordingSmsManager.refuse = false
        repeat(2) { SmsSender.send(context, "+919811111111", "Hello", replaces = old) }
        assertEquals(1, RecordingSmsManager.texts.size)
        assertEquals(1, db.count("sms"))
    }

    @Test fun aMessageThatWasNotDeliveredCanBeSentAgain() {
        val uri = outgoing()
        context.contentResolver.update(uri, android.content.ContentValues().apply {
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT); put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_FAILED)
        }, null, null)
        assertTrue(SmsSender.send(context, "+919811111111", "Hello", replaces = ContentUris.parseId(uri)))
        assertEquals(Telephony.Sms.MESSAGE_TYPE_OUTBOX.toString(), onlyRow()["type"])
        assertEquals(1, RecordingSmsManager.texts.size)
    }

    @Test fun ifTheFailedOneCannotBeRemovedNothingIsLeftSending() {
        RecordingSmsManager.refuse = true
        SmsSender.send(context, "+919811111111", "Hello")
        val old = onlyRow()["_id"]!!
        RecordingSmsManager.refuse = false
        db.refuseDeletes = true
        SmsSender.send(context, "+919811111111", "Hello", replaces = old.toLong())
        assertEquals(old, onlyRow()["_id"])
        assertEquals(Telephony.Sms.MESSAGE_TYPE_FAILED.toString(), onlyRow()["type"])
        assertTrue(RecordingSmsManager.texts.isEmpty())
    }

    @Test fun sendingAgainThatFailsKeepsTheMessageToTryOnceMore() {
        RecordingSmsManager.refuse = true
        SmsSender.send(context, "+919811111111", "Hello")
        SmsSender.send(context, "+919811111111", "Hello", replaces = onlyRow()["_id"]!!.toLong())
        assertEquals(Telephony.Sms.MESSAGE_TYPE_FAILED.toString(), onlyRow()["type"])
        assertEquals("Hello", onlyRow()["body"])
    }

    // --- SendStatusReceiver ---

    private fun outgoing(): Uri = MessageStore(context).insertOutgoing("+919811111111", "Hello", null)!!

    private fun status(action: String, uri: Uri, code: Int, pdu: ByteArray? = null) =
        SendStatusReceiver().receive(
            context,
            Intent(action, uri).apply { pdu?.let { putExtra("pdu", it); putExtra("format", "3gpp") } },
            code,
        )

    @Test fun radioOkMovesToSentAndAnErrorToFailed() {
        val ok = outgoing()
        status(SendStatusReceiver.ACTION_SENT, ok, Activity.RESULT_OK)
        val bad = outgoing()
        status(SendStatusReceiver.ACTION_SENT, bad, SmsManager.RESULT_ERROR_NO_SERVICE)
        assertEquals(
            listOf(Telephony.Sms.MESSAGE_TYPE_SENT.toString(), Telephony.Sms.MESSAGE_TYPE_FAILED.toString()),
            db.rows("sms").map { it["type"] },
        )
    }

    @Test fun deliveryReportsAreReadFromTheCarriersStatus() {
        fun deliveredStatus(code: Int, pdu: ByteArray?): String? {
            val uri = outgoing()
            status(SendStatusReceiver.ACTION_SENT, uri, Activity.RESULT_OK)
            status(SendStatusReceiver.ACTION_DELIVERED, uri, code, pdu)
            return db.rows("sms", "_id = ${ContentUris.parseId(uri)}").single()["status"]
        }
        val complete = Telephony.Sms.STATUS_COMPLETE.toString()
        val failed = Telephony.Sms.STATUS_FAILED.toString()
        val pending = Telephony.Sms.STATUS_PENDING.toString()
        assertEquals(complete, deliveredStatus(Activity.RESULT_OK, GsmPdu.statusReport("+919811111111", 0x00)))
        // "Still trying" from the carrier must not show as delivered, nor as failed.
        assertEquals(pending, deliveredStatus(Activity.RESULT_OK, GsmPdu.statusReport("+919811111111", 0x20)))
        assertEquals(failed, deliveredStatus(Activity.RESULT_OK, GsmPdu.statusReport("+919811111111", 0x41)))
        assertEquals(failed, deliveredStatus(Activity.RESULT_CANCELED, null))
        // Some phones send no report PDU at all; RESULT_OK alone then means delivered.
        assertEquals(complete, deliveredStatus(Activity.RESULT_OK, null))
    }

    @Test fun statusWithoutAMessageIsIgnored() {
        SendStatusReceiver().receive(context, Intent(SendStatusReceiver.ACTION_SENT), Activity.RESULT_OK)
        assertEquals(0, db.count("sms"))
    }

    // --- Replying from a notification, and "respond via message" from the phone app ---

    @Test fun notificationReplySendsAndMarksTheChatRead() {
        val store = MessageStore(context)
        store.insertIncoming("+919811111111", "Are you coming?", 1_000, null)
        val thread = db.threadFor(listOf("+919811111111"))
        val intent = Intent(NotificationActionReceiver.ACTION_REPLY)
            .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, thread)
            .putExtra(NotificationActionReceiver.EXTRA_ADDRESS, "+919811111111")
            .putExtra(NotificationActionReceiver.EXTRA_SUB_ID, 1)
        androidx.core.app.RemoteInput.addResultsToIntent(
            arrayOf(androidx.core.app.RemoteInput.Builder(app.sandesh.notify.Notifications.KEY_REPLY).build()),
            intent,
            android.os.Bundle().apply { putCharSequence(app.sandesh.notify.Notifications.KEY_REPLY, "Yes, 10 minutes") },
        )
        NotificationActionReceiver().receive(context, intent)

        val sent = RecordingSmsManager.texts.single()
        assertEquals("+919811111111", sent.to)
        assertEquals(listOf("Yes, 10 minutes"), sent.parts)
        assertEquals(1, sent.subId)
        assertEquals(0, db.count("sms", "read = 0"))
        assertEquals(1, db.count("sms", "type = ${Telephony.Sms.MESSAGE_TYPE_OUTBOX} AND thread_id = $thread"))
    }

    @Test fun markAsReadFromTheNotificationSendsNothing() {
        MessageStore(context).insertIncoming("+919811111111", "Hi", 1_000, null)
        val thread = db.threadFor(listOf("+919811111111"))
        NotificationActionReceiver().receive(
            context,
            Intent(NotificationActionReceiver.ACTION_MARK_READ)
                .putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, thread)
                .putExtra(NotificationActionReceiver.EXTRA_ADDRESS, "+919811111111"),
        )
        assertEquals(0, db.count("sms", "read = 0"))
        assertTrue(RecordingSmsManager.texts.isEmpty())
    }

    @Test fun respondViaMessageSendsToEveryRecipientOnTheSavedSim() {
        Prefs.get(context).updateDefaultSim(4)
        val service = Robolectric.buildService(HeadlessSmsSendService::class.java).create().get()
        service.onStartCommand(
            Intent(android.telephony.TelephonyManager.ACTION_RESPOND_VIA_MESSAGE, Uri.parse("smsto:+919811111111;+919822222222"))
                .putExtra(Intent.EXTRA_TEXT, "Can't talk now, call you later"),
            0, 1,
        )
        eventually { RecordingSmsManager.texts.size == 2 }
        assertEquals(listOf("+919811111111", "+919822222222"), RecordingSmsManager.texts.map { it.to })
        assertTrue(RecordingSmsManager.texts.all { it.subId == 4 && it.parts == listOf("Can't talk now, call you later") })
    }

    @Test fun respondViaMessageWithoutTextSendsNothing() {
        val service = Robolectric.buildService(HeadlessSmsSendService::class.java).create().get()
        // Both are turned away before any work is queued, and the service stops itself.
        service.onStartCommand(Intent(android.telephony.TelephonyManager.ACTION_RESPOND_VIA_MESSAGE, Uri.parse("smsto:+919811111111")), 0, 1)
        assertTrue(shadowOf(service).isStoppedBySelf)
        service.onStartCommand(Intent("something.else"), 0, 2)
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertTrue(RecordingSmsManager.texts.isEmpty())
        assertNull(db.rows("sms").firstOrNull())
    }
}

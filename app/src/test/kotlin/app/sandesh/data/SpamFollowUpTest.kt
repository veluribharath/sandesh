package app.sandesh.data

import android.Manifest
import android.app.NotificationManager
import android.content.ContentValues
import android.provider.Telephony
import app.sandesh.notify.Notifications
import app.sandesh.settings.Feature
import app.sandesh.settings.Prefs
import app.sandesh.testing.FakeTelephonyProvider
import app.sandesh.testing.resetAppSingletons
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A scam chat stays in Spam, silently, when the scammer follows up with a harmless text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpamFollowUpTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val scam = "Your KYC is pending and your account will be blocked today. Call 9876543210 now."
    private val harmless = "Sir kindly do it fast"
    private val stranger = "+919844444444"
    private val now = System.currentTimeMillis()
    private val minute = 60_000L
    private val day = 24 * 60 * minute

    @Before fun setUp() {
        resetAppSingletons()
        SandeshIndex.resetForTests()
        Robolectric.setupContentProvider(FakeSmsProvider::class.java, "sms")
        Prefs.get(context).setFeature(Feature.SPAM, true)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun insert(address: String, body: String, date: Long, type: Int = Telephony.Sms.MESSAGE_TYPE_INBOX) {
        context.contentResolver.insert(Telephony.Sms.CONTENT_URI, ContentValues().apply {
            put(Telephony.Sms.THREAD_ID, 1L)
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, date)
            put(Telephony.Sms.TYPE, type)
            put(Telephony.Sms.READ, 0)
        })
    }

    private fun isSpam() = MessageStore(context).conversations().single().isSpam

    private fun alerts(address: String, body: String): Int {
        Notifications.showIncoming(context, address, body, threadId = 1L)
        return shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.size
    }

    @Test fun aHarmlessFollowUpStaysInSpamWithoutAnAlert() {
        insert(stranger, scam, now - 5 * minute)
        assertEquals("sanity: the scam is caught", true, isSpam())

        insert(stranger, harmless, now) // the incremental sync
        assertEquals(true, isSpam())
        assertEquals(0, alerts(stranger, harmless))

        SandeshIndex.get(context).reclassify()
        assertEquals("after a settings change", true, isSpam())
        assertEquals("after a rebuild", true, MessageStore(context).conversations(forceFullSync = true).single().isSpam)
    }

    @Test fun notSpamStillWins() {
        insert(stranger, scam, now - 5 * minute)
        insert(stranger, harmless, now)
        SpamFilter.get(context).markNotSpam(listOf(stranger))
        assertEquals(false, isSpam())
        assertEquals(1, alerts(stranger, harmless))
    }

    @Test fun replyingBringsTheChatBackForGood() {
        insert(stranger, scam, now - 5 * minute)
        insert(stranger, "Who is this?", now - 2 * minute, Telephony.Sms.MESSAGE_TYPE_SENT)
        insert(stranger, harmless, now)
        assertEquals(false, isSpam())
        assertEquals(1, alerts(stranger, harmless))
    }

    @Test fun replyingWithAPhotoCountsToo() {
        val provider = FakeTelephonyProvider.install()
        try {
            insert(stranger, scam, now - 5 * minute)
            context.contentResolver.insert(Telephony.Mms.CONTENT_URI, ContentValues().apply {
                put(Telephony.Mms.THREAD_ID, 1L)
                put(Telephony.Mms.DATE, (now - 2 * minute) / 1000)
                put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_SENT)
                put(Telephony.Mms.MESSAGE_TYPE, 128) // m-send-req
                put(Telephony.Mms.READ, 1)
            })
            insert(stranger, harmless, now)
            assertEquals(false, isSpam())
            assertEquals(1, alerts(stranger, harmless))
        } finally { provider.shutdown() }
    }

    /** Only the words services use for codes count from a phone number, as in the inbox. */
    @Test fun aScammersOwnCodeDoesNotBringTheChatBack() {
        val followUp = "Sir my SBI employee code is 4582, call me"
        insert(stranger, scam, now - 5 * minute)
        insert(stranger, followUp, now)
        assertEquals(true, isSpam())
        assertEquals(0, alerts(stranger, followUp))
    }

    @Test fun anOldFlagWearsOff() {
        insert(stranger, scam, now - 40 * day)
        insert(stranger, harmless, now)
        assertEquals(false, isSpam())
        assertEquals(1, alerts(stranger, harmless))
    }

    @Test fun oneBadTextDoesNotHideABanksRealAlerts() {
        val debit = "Rs.499.00 debited from A/c XX1234 to VPA swiggy@icici on 01-12-26."
        insert("AX-HDFCBK-S", "Update now http://hdfc-kyc.xyz", now - 5 * minute)
        assertEquals("sanity: the bad link is caught", true, isSpam())
        insert("AX-HDFCBK-S", debit, now)
        assertEquals(false, isSpam())
        assertEquals(1, alerts("AX-HDFCBK-S", debit))
    }

    @Test fun aCodeIsNeverSilenced() {
        val otp = "482913 is your OTP for login. Do not share it."
        insert(stranger, scam, now - 5 * minute)
        insert(stranger, otp, now)
        assertEquals(1, alerts(stranger, otp))
    }
}

package app.sandesh.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Looper
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import app.sandesh.core.Category
import app.sandesh.data.Blocking
import app.sandesh.data.Drafts
import app.sandesh.data.MessageStore
import app.sandesh.data.SandeshIndex
import app.sandesh.data.SpamFilter
import app.sandesh.notify.VisibleChat
import app.sandesh.settings.Feature
import app.sandesh.settings.Prefs
import app.sandesh.sms.SmsDeliverReceiver
import app.sandesh.testing.FakeBlockedNumbersProvider
import app.sandesh.testing.FakeTelephonyProvider
import app.sandesh.testing.GsmPdu
import app.sandesh.testing.RecordingSmsManager
import app.sandesh.testing.receive
import app.sandesh.testing.resetAppSingletons
import app.sandesh.testing.smsDeliverIntent
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSubscriptionManager

/** Where search, new-message alerts, codes, blocking, drafts and "Send again" meet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [RecordingSmsManager::class])
class CombinedFeaturesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: FakeTelephonyProvider
    private lateinit var vm: InboxViewModel
    private val owner = ViewModelStore()
    private val friend = "+919811111111"
    private val friendThread get() = db.threadFor(listOf(friend))
    private val notifications get() = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    @Before fun setUp() {
        resetAppSingletons()
        VisibleChat.resetForTests()
        RecordingSmsManager.clear()
        ShadowSubscriptionManager.setDefaultSmsSubscriptionId(-1)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = FakeTelephonyProvider.install()
        FakeBlockedNumbersProvider.install()
        MessageStore(context).insertIncoming(friend, "Are you home?", 1_000, null)
        Prefs.get(context).setFeature(Feature.RECENTLY_DELETED, true)
        vm = ViewModelProvider(owner, ViewModelProvider.AndroidViewModelFactory.getInstance(context))[InboxViewModel::class.java]
        waitUntil { vm.conversations.value?.size == 1 }
    }

    @After fun tearDown() {
        val job = vm.viewModelScope.coroutineContext[Job]!!
        owner.clear()
        val end = System.currentTimeMillis() + 5_000
        while (!job.isCompleted && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        VisibleChat.resetForTests()
        db.shutdown()
    }

    private fun waitUntil(check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (runCatching(check).getOrDefault(false)) return
            Thread.sleep(20)
        }
        throw AssertionError("condition not met in time")
    }

    private fun sms(from: String, text: String) = SmsDeliverReceiver().receive(context, smsDeliverIntent(GsmPdu.deliver(from, text)))
    private fun chat(address: String) = MessageStore(context).conversations().single { it.address == address }
    private fun title(n: Notification) = n.extras.getCharSequence("android.title").toString()
    private fun lines(n: Notification) =
        NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)!!.messages.map { it.text.toString() }

    // Codes (50) + blocking (51)
    @Test fun aBlockedBusinessKeepsItsJoinedCodesButNotItsCoupons() {
        Blocking.block(context, "AD-GOOGLE")
        sms("VM-GOOGLE-S", "Use code 2025 for 20% off your next order")
        assertTrue("a coupon is not a code", notifications.isEmpty())
        assertEquals(SpamFilter.BLOCKED_REASON, chat("VM-GOOGLE-S").spamReason)
        sms("JD-GOOGLE-S", "G-482913 is your Google verification code")
        assertTrue(title(notifications.single()).contains("482913"))
        assertFalse(chat("JD-GOOGLE-S").isSpam)
        assertEquals(Category.OTP, chat("JD-GOOGLE-S").category)
    }

    // Alerts (48) + blocking (51) + drafts (52)
    @Test fun blockingAPersonClearsTheirAlertsAndDraft() {
        sms(friend, "Hello?")
        sms(friend, "Pick up")
        assertEquals(listOf("Hello?", "Pick up"), lines(notifications.single()))
        Drafts.get(context).save(friend, "Leave me")
        vm.block(friend, friendThread)
        waitUntil { db.count("sms") == 0 && notifications.isEmpty() && Drafts.get(context).of(friend) == null }
    }

    // Alerts (48) + drafts (52)
    @Test fun undoBringsBackTheDraftAndTheNextAlertStartsAfresh() {
        sms(friend, "Hello?")
        Drafts.get(context).save(friend, "Reaching by 8")
        vm.deleteThreads(listOf(friendThread))
        waitUntil { db.count("sms") == 0 && notifications.isEmpty() && Drafts.get(context).of(friend) == null }
        vm.undoDelete()
        waitUntil { db.count("sms") == 2 && Drafts.get(context).of(friend) == "Reaching by 8" }
        sms(friend, "Well?")
        assertEquals(listOf("Well?"), lines(notifications.single()))
    }

    // Alerts (48) + "Send again" (52)
    @Test fun sendingAgainInTheOpenChatWhileTextsArrive() {
        vm.open(friendThread)
        VisibleChat.shown(friendThread)
        waitUntil { vm.messages.value.size == 1 }
        RecordingSmsManager.refuse = true
        vm.send(friend, "Yes", null)
        waitUntil { MessageStore(context).messages(friendThread).any { it.isFailed } }
        sms(friend, "Are you there?")
        RecordingSmsManager.refuse = false
        vm.resend(friend, MessageStore(context).messages(friendThread).single { it.isFailed }, null)
        waitUntil { RecordingSmsManager.texts.size == 1 }
        waitUntil { vm.messages.value.map { it.body } == listOf("Are you home?", "Are you there?", "Yes") }
        assertTrue(vm.messages.value.none { it.isFailed })
        assertTrue(notifications.isEmpty())
        waitUntil { db.count("sms", "read = 0 AND type = ${Telephony.Sms.MESSAGE_TYPE_INBOX}") == 0 }
    }

    // Search (47) + codes (50) + blocking (51) + "Send again" (52)
    @Test fun searchFindsAmountsAndCodesFromBlockedSendersAndNoOldTry() {
        Blocking.block(context, "AD-HDFCBK")
        sms("VM-HDFCBK", "Mega sale! Loan of Rs 45,000 at 0% interest. Apply now, T&C apply.")
        sms("JD-GOOGLE-S", "G-482913 is your Google verification code")
        RecordingSmsManager.refuse = true
        vm.send(friend, "I sent you 45,000", null)
        waitUntil { MessageStore(context).messages(friendThread).any { it.isFailed } }
        RecordingSmsManager.refuse = false
        vm.resend(friend, MessageStore(context).messages(friendThread).single { it.isFailed }, null)
        waitUntil { RecordingSmsManager.texts.size == 1 }
        val index = SandeshIndex.get(context)
        MessageStore(context).conversations() // brings the index up to date
        fun find(q: String) = index.searchMessages(q)
        assertEquals(setOf("VM-HDFCBK", friend), find("45000").map { it.address }.toSet())
        assertEquals("the failed try is gone from search", 1, find("45000").count { it.address == friend })
        assertEquals("JD-GOOGLE-S", find("482913").single().address)
        assertNull(find("45000").firstOrNull { it.isFailed })
    }
}

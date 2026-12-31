package app.sandesh.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.sandesh.MainActivity
import app.sandesh.core.Category
import app.sandesh.data.SavedOverrides
import app.sandesh.data.SpamFilter
import app.sandesh.otp.CopyOtpReceiver
import app.sandesh.settings.NotifyMode
import app.sandesh.settings.Prefs
import app.sandesh.sms.NotificationActionReceiver
import app.sandesh.testing.resetAppSingletons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * New-message notifications: the right channel (and sound) for each tab, the OTP in the title
 * with a Copy button, codes hidden on the lock screen, quick reply for people only, and none
 * at all for spam or a tab the person switched off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val nm get() = context.getSystemService(NotificationManager::class.java)
    private val all get() = shadowOf(nm).allNotifications

    @Before fun setUp() {
        resetAppSingletons()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private val Notification.title get() = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    private val Notification.actionTitles get() = actions.orEmpty().map { it.title.toString() }

    @Test fun aPersonalMessageAlertsWithReplyAndMarkAsRead() {
        Notifications.showIncoming(context, "+919811111111", "Reached home", threadId = 42, subId = 1)
        val n = all.single()
        assertEquals("personal", n.channelId)
        assertEquals("+919811111111", n.title)
        assertEquals("Reached home", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(listOf("Reply", "Mark as read"), n.actionTitles)
        assertNotNull("reply takes typed text", n.actions[0].remoteInputs?.singleOrNull { it.resultKey == Notifications.KEY_REPLY })
        assertTrue(n.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertNull("shown in full on the lock screen unless asked", n.publicVersion)
        assertNull("alerts with sound", n.group)

        // Tapping it opens this conversation.
        val open = shadowOf(n.contentIntent).savedIntent
        assertEquals(MainActivity.ACTION_OPEN_THREAD, open.action)
        assertEquals(42L, open.getLongExtra(MainActivity.EXTRA_THREAD_ID, -1))
        // The buttons carry the chat and the SIM it came in on, so a reply goes back the same way.
        val reply = shadowOf(n.actions[0].actionIntent).savedIntent
        assertEquals(NotificationActionReceiver.ACTION_REPLY, reply.action)
        assertEquals(42L, reply.getLongExtra(NotificationActionReceiver.EXTRA_THREAD_ID, -1))
        assertEquals("+919811111111", reply.getStringExtra(NotificationActionReceiver.EXTRA_ADDRESS))
        assertEquals(1, reply.getIntExtra(NotificationActionReceiver.EXTRA_SUB_ID, -1))
        assertTrue("reply must be mutable for the typed text", !shadowOf(n.actions[0].actionIntent).isImmutable)
        assertTrue(shadowOf(n.actions[1].actionIntent).isImmutable)
    }

    @Test fun anOtpShowsTheCodeWithCopyAndHidesItOnTheLockScreen() {
        Notifications.showIncoming(context, "AX-HDFCBK", "482913 is your OTP for login. Do not share it with anyone.", threadId = 7)
        val n = all.single()
        assertEquals("otp", n.channelId)
        assertTrue(n.title!!, n.title!!.startsWith("OTP 482913 · "))
        assertEquals(listOf("Copy 482913", "Mark as read"), n.actionTitles)
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertNotNull(n.publicVersion)
        assertEquals("OTP received", n.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertTrue("no code on the lock screen", n.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT).toString().none { it.isDigit() })
        assertEquals(10 * 60 * 1000L, n.timeoutAfter)

        // Copy puts the code on the clipboard, marked sensitive, and clears the notification.
        val copy = shadowOf(n.actions[0].actionIntent).savedIntent
        CopyOtpReceiver().onReceive(context, copy)
        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip!!
        assertEquals("482913", clip.getItemAt(0).text.toString())
        assertTrue(clip.description.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
        assertTrue(all.isEmpty())
    }

    @Test fun withCopyTurnedOffTheCodeStaysOutOfTheTitle() {
        Prefs.get(context).updateOtpCopyInNotification(false)
        Notifications.showIncoming(context, "AX-HDFCBK", "482913 is your OTP for login. Do not share it.", threadId = 7)
        val n = all.single()
        assertTrue(n.title!!, !n.title!!.contains("482913"))
        assertEquals(listOf("Mark as read"), n.actionTitles)
        assertNotNull("still hidden on the lock screen", n.publicVersion)
    }

    @Test fun bankAlertsGoToTheirOwnChannelWithoutQuickReply() {
        Notifications.showIncoming(context, "AX-HDFCBK-S", "Rs.499.00 debited from A/c XX1234 to VPA swiggy@icici on 01-12-25.", threadId = 9)
        val n = all.single()
        assertEquals("transactions", n.channelId)
        assertEquals(listOf("Mark as read"), n.actionTitles)
    }

    @Test fun promotionsAreSilentByDefaultAndCanBeTurnedOff() {
        val offer = "Flat 50% off on all shoes this weekend only. Shop now at our stores."
        Notifications.showIncoming(context, "VM-SHOPPR", offer, threadId = 11)
        val n = all.single()
        assertEquals(Notifications.channelId(Category.PROMOTIONS), n.channelId)
        // NotificationCompat's "silent": no sound, filed in its silent group.
        assertEquals("silent", n.group)
        assertEquals(Notification.GROUP_ALERT_SUMMARY, n.groupAlertBehavior)

        nm.cancelAll()
        Prefs.get(context).updateNotifyMode(Category.PROMOTIONS, NotifyMode.OFF)
        Notifications.showIncoming(context, "VM-SHOPPR", offer, threadId = 11)
        assertTrue(all.isEmpty())
    }

    @Test fun aSenderMovedToAnotherTabAlertsInThatTab() {
        SavedOverrides.move(context, listOf("VM-SHOPPR" to Category.PROMOTIONS), Category.PERSONAL)
        Notifications.showIncoming(context, "VM-SHOPPR", "Flat 50% off on all shoes this weekend only.", threadId = 11)
        assertEquals("personal", all.single().channelId)
    }

    @Test fun spamMakesNoNotification() {
        SpamFilter.get(context).report(listOf("+919877777777"))
        Notifications.showIncoming(context, "+919877777777", "Hello", threadId = 13)
        assertTrue(all.isEmpty())
    }

    @Test fun groupMessagesHaveNoQuickReplyAndAreNeverSpam() {
        // One member was reported, and the text would trip the scam rules from a lone number.
        Prefs.get(context).setFeature(app.sandesh.settings.Feature.SPAM, true)
        SpamFilter.get(context).report(listOf("+919811111111"))
        val scammy = "Your KYC is pending and your account will be blocked today. Call 9876543210 now."
        Notifications.showIncoming(context, "+919811111111", scammy, threadId = 14)
        assertTrue("sanity: the same text one-to-one is silenced", all.isEmpty())

        Notifications.showIncoming(context, "+919811111111", scammy, threadId = 14, group = true, chatAddress = "+919811111111, +919822222222")
        assertEquals(listOf("Mark as read"), all.single().actionTitles)
    }

    @Test fun hideOnLockScreenHidesEveryMessage() {
        Prefs.get(context).updateHideOnLockScreen(true)
        Notifications.showIncoming(context, "+919811111111", "Private note", threadId = 15)
        val n = all.single()
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals("New message", n.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }

    @Test fun withoutPermissionNothingIsPosted() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Notifications.showIncoming(context, "+919811111111", "Hi", threadId = 16)
        Notifications.showMmsFailed(context, "+919811111111")
        assertTrue(all.isEmpty())
    }

    @Test fun oneNotificationPerChatAndCancelThreadClearsIt() {
        Notifications.showIncoming(context, "+919811111111", "first", threadId = 17)
        Notifications.showIncoming(context, "+919811111111", "second", threadId = 17)
        Notifications.showIncoming(context, "+919822222222", "other chat", threadId = 18)
        assertEquals(2, all.size)
        Notifications.cancelThread(context, 17)
        assertEquals(listOf("other chat"), all.map { it.extras.getCharSequence(Notification.EXTRA_TEXT).toString() })
    }

    private val Notification.texts get() =
        NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(this)?.messages?.map { it.text.toString() }

    @Test fun severalTextsFromAPersonAllShowUntilTheChatIsRead() {
        Notifications.showIncoming(context, "+919811111111", "Reached the station", threadId = 17)
        Notifications.showIncoming(context, "+919811111111", "Train is late", threadId = 17)
        Notifications.showIncoming(context, "+919822222222", "Other chat", threadId = 18)
        // Even once the person is moved to Bank, their texts join up.
        SavedOverrides.move(context, listOf("+919811111111" to Category.PERSONAL), Category.TRANSACTIONS)
        Notifications.showIncoming(context, "+919811111111", "Rs.500 debited from A/c XX1234 on 01-12-25", threadId = 17)
        val n = all.single { it.texts!!.size > 1 }
        assertEquals(listOf("Reached the station", "Train is late", "Rs.500 debited from A/c XX1234 on 01-12-25"), n.texts)
        assertEquals("+919811111111", n.title)
        assertEquals("transactions", n.channelId)
        assertEquals(listOf("Other chat"), all.single { it !== n }.texts)

        Notifications.cancelThread(context, 17)
        Notifications.showIncoming(context, "+919811111111", "Boarding now", threadId = 17)
        assertTrue("texts already read don't come back", all.any { it.texts == listOf("Boarding now") })
    }

    @Test fun textsAnsweredWithAQuickReplyDontComeBack() {
        Notifications.showIncoming(context, "+919811111111", "Coming?", threadId = 17)
        // What Android 15 does to a notification it keeps up after a quick reply.
        all.single().flags = all.single().flags or 0x00010000
        Notifications.showIncoming(context, "+919811111111", "Great", threadId = 17)
        assertEquals(listOf("Great"), all.single().texts)
    }

    @Test fun aPersonsCodeStaysApartFromTheirOtherTexts() {
        Notifications.showIncoming(context, "+919811111111", "Sending the code", threadId = 17)
        Notifications.showIncoming(context, "+919811111111", "482913 is your OTP for login. Do not share it.", threadId = 17)
        Notifications.showIncoming(context, "+919811111111", "Got it?", threadId = 17)
        assertEquals("Copy 482913", all.single { it.channelId == "otp" }.actionTitles.first())
        assertEquals(listOf("Sending the code", "Got it?"), all.single { it.channelId == "personal" }.texts)
    }

    @Test fun aGroupShowsWhoSaidWhat() {
        val everyone = "+919811111111, +919822222222"
        Notifications.showIncoming(context, "+919811111111", "Dinner at 8?", threadId = 19, group = true, chatAddress = everyone)
        Notifications.showIncoming(context, "+919822222222", "Yes", threadId = 19, group = true, chatAddress = everyone)
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(all.single())!!
        assertEquals(everyone, style.conversationTitle.toString())
        assertEquals(
            listOf("+919811111111" to "Dinner at 8?", "+919822222222" to "Yes"),
            style.messages.map { it.person!!.name.toString() to it.text.toString() },
        )
    }

    @Test fun hiddenOnTheLockScreenStaysHiddenWithSeveralTexts() {
        Prefs.get(context).updateHideOnLockScreen(true)
        repeat(2) { Notifications.showIncoming(context, "+919811111111", "Private $it", threadId = 15) }
        val n = all.single()
        assertEquals(listOf("Private 0", "Private 1"), n.texts)
        assertEquals("New message", n.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertNull(n.publicVersion.texts)
    }

    @Test fun aBankOrShopShowsOnlyItsNewestText() {
        for ((id, sender) in listOf(7L to "AX-HDFCBK-S", 8L to "AD-MYNTRA-P")) {
            Notifications.showIncoming(context, sender, "Rs.499.00 debited from A/c XX1234", threadId = id)
            Notifications.showIncoming(context, sender, "Rs.250.00 debited from A/c XX1234", threadId = id)
        }
        assertEquals(List(2) { "Rs.250.00 debited from A/c XX1234" }, all.map { it.extras.getCharSequence(Notification.EXTRA_TEXT).toString() })
        assertTrue(all.all { it.texts == null })
    }

    @Test fun aChatOpenedMeanwhileKeepsNoNotification() {
        VisibleChat.shown(17)
        Notifications.showIncoming(context, "+919811111111", "Hi", threadId = 17)
        Notifications.showIncoming(context, "+919822222222", "Hello", threadId = 18)
        assertEquals(listOf("Hello"), all.single().texts)
    }

    @Test fun theBanksNextTextLeavesTheOtpAndItsCopyButton() {
        val otp = "482913 is your OTP for login. Do not share it."
        val debit = "Rs.499.00 debited from A/c XX1234 to VPA swiggy@icici on 01-12-25."
        Notifications.showIncoming(context, "AX-HDFCBK-S", otp, threadId = 7)
        Notifications.showIncoming(context, "AX-HDFCBK-S", debit, threadId = 7)
        assertEquals(setOf("otp", "transactions"), all.map { it.channelId }.toSet())

        // A newer code does replace the old one, and Copy clears only the code.
        Notifications.showIncoming(context, "AX-HDFCBK-S", "551234 is your OTP for login. Do not share it.", threadId = 7)
        val code = all.single { it.channelId == "otp" }
        assertEquals("Copy 551234", code.actionTitles.first())
        CopyOtpReceiver().onReceive(context, shadowOf(code.actions[0].actionIntent).savedIntent)
        assertEquals(listOf("transactions"), all.map { it.channelId })

        Notifications.showIncoming(context, "AX-HDFCBK-S", otp, threadId = 7)
        Notifications.cancelThread(context, 7)
        assertTrue("reading the chat clears both", all.isEmpty())
    }

    @Test fun everyTabHasAChannelThatCanAlert() {
        Notifications.createChannels(context)
        listOf(Category.PERSONAL, Category.OTP, Category.TRANSACTIONS, Category.PROMOTIONS).forEach { c ->
            assertEquals(c.name, NotificationManager.IMPORTANCE_HIGH, nm.getNotificationChannel(Notifications.channelId(c)).importance)
        }
        assertNull(nm.getNotificationChannel("promotions")) // the old low-importance channel isn't used
    }

    @Test fun mmsFailureSaysWhoFrom() {
        Notifications.showMmsFailed(context, null)
        assertEquals("Couldn't download MMS from someone", all.single().title)
    }

    @Test fun copyOtpWithoutACodeDoesNothing() {
        CopyOtpReceiver().onReceive(context, Intent())
        assertNull(context.getSystemService(ClipboardManager::class.java).primaryClip)
    }
}

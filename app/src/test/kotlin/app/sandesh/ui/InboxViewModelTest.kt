package app.sandesh.ui

import android.Manifest
import android.app.NotificationManager
import android.os.Looper
import android.provider.Telephony
import app.sandesh.core.Category
import app.sandesh.data.MessageStore
import app.sandesh.notify.Notifications
import app.sandesh.settings.Feature
import app.sandesh.settings.Prefs
import app.sandesh.testing.FakeTelephonyProvider
import app.sandesh.testing.RecordingSmsManager
import app.sandesh.testing.resetAppSingletons
import androidx.lifecycle.viewModelScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSubscriptionManager

/** The inbox's actions end to end: open, send, delete with undo, delete for good. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [RecordingSmsManager::class])
class InboxViewModelTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: FakeTelephonyProvider
    private lateinit var vm: InboxViewModel
    private val owner = androidx.lifecycle.ViewModelStore()

    @Before fun setUp() {
        resetAppSingletons()
        RecordingSmsManager.clear()
        ShadowSubscriptionManager.setDefaultSmsSubscriptionId(-1)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = FakeTelephonyProvider.install()
        val store = MessageStore(context)
        store.insertIncoming("+919811111111", "Are you home?", 1_000, null)
        store.insertIncoming("+919811111111", "Call me", 2_000, null)
        store.insertIncoming("AX-HDFCBK", "482913 is your OTP for login. Do not share it with anyone.", 3_000, null)
    }

    @After fun tearDown() {
        // Stop the model's background work before Robolectric tears down the app.
        // Cancel the model's work and let it wind down before the fake database closes.
        if (::vm.isInitialized) {
            val job = vm.viewModelScope.coroutineContext[kotlinx.coroutines.Job]!!
            owner.clear()
            val end = System.currentTimeMillis() + 5_000
            while (!job.isCompleted && System.currentTimeMillis() < end) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
        }
        db.shutdown()
    }

    /** Runs the main thread's queued work while waiting for the model's IO work to land. */
    private fun waitUntil(check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (runCatching(check).getOrDefault(false)) return
            Thread.sleep(20)
        }
        throw AssertionError("condition not met in time")
    }

    private fun start(bin: Boolean): InboxViewModel {
        Prefs.get(context).setFeature(Feature.RECENTLY_DELETED, bin)
        // Not getInstance(): that keeps the first test's app, and its files, for every later test.
        vm = androidx.lifecycle.ViewModelProvider(owner, androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(context))[InboxViewModel::class.java]
        waitUntil { vm.conversations.value?.size == 2 }
        return vm
    }

    private val friendThread get() = db.threadFor(listOf("+919811111111"))

    @Test fun theInboxLoadsSortedIntoTabs() {
        start(bin = false)
        val chats = vm.conversations.value!!
        assertEquals(setOf(Category.PERSONAL, Category.OTP), chats.map { it.category }.toSet())
        assertEquals(2, chats.single { it.category == Category.PERSONAL }.unread)
    }

    @Test fun openingAChatReadsItAndClearsItsNotification() {
        start(bin = false)
        Notifications.showIncoming(context, "+919811111111", "Call me", friendThread)
        vm.open(friendThread)
        waitUntil { vm.messages.value.size == 2 }
        assertEquals(listOf("Are you home?", "Call me"), vm.messages.value.map { it.body })
        waitUntil { db.count("sms", "thread_id = $friendThread AND read = 0") == 0 }
        assertTrue(shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.isEmpty())
    }

    @Test fun comingBackToAnOpenChatReadsWhatArrivedMeanwhile() {
        start(bin = false)
        vm.open(friendThread)
        waitUntil { db.count("sms", "thread_id = $friendThread AND read = 0") == 0 }
        MessageStore(context).insertIncoming("+919811111111", "Still there?", 4_000, null)
        Notifications.showIncoming(context, "+919811111111", "Still there?", friendThread)
        vm.backInFront(friendThread)
        waitUntil { db.count("sms", "thread_id = $friendThread AND read = 0") == 0 }
        assertTrue(shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.isEmpty())
    }

    private val shown get() = shadowOf(context.getSystemService(NotificationManager::class.java)).size()

    @Test fun aChatThatIsntOpenIsLeftAloneWhenSandeshComesBack() {
        start(bin = false)
        vm.open(db.threadFor(listOf("AX-HDFCBK")))
        waitUntil { db.count("sms", "read = 0") == 2 }
        Notifications.showIncoming(context, "+919811111111", "Call me", friendThread)
        vm.backInFront(friendThread)
        Thread.sleep(200) // give a wrongly started read time to land
        assertEquals(2, db.count("sms", "read = 0"))
        assertEquals(1, shown)
    }

    @Test fun deletingAChatForGoodClearsItsNotification() {
        start(bin = false)
        Notifications.showIncoming(context, "+919811111111", "Call me", friendThread)
        vm.deleteThreads(listOf(friendThread))
        waitUntil { shown == 0 }
        assertEquals(0, db.count("sms", "address = '+919811111111'"))
    }

    @Test fun movingAChatToRecentlyDeletedClearsItsNotification() {
        start(bin = true)
        Notifications.showIncoming(context, "+919811111111", "Call me", friendThread)
        vm.deleteThreads(listOf(friendThread))
        waitUntil { shown == 0 }
        assertEquals(0, db.count("sms", "address = '+919811111111'"))
    }

    @Test fun aChatThatCouldntBeDeletedKeepsItsNotification() {
        start(bin = true)
        app.sandesh.data.RecentlyDeleted.get(context)
        // Stands in for a full phone: the copy into Recently deleted fails.
        android.database.sqlite.SQLiteDatabase.openDatabase(
            context.getDatabasePath("recently_deleted.db").path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE,
        ).use { it.execSQL("DROP TABLE batches") }
        Notifications.showIncoming(context, "+919811111111", "Call me", friendThread)
        vm.deleteThreads(listOf(friendThread))
        waitUntil { org.robolectric.shadows.ShadowToast.getTextOfLatestToast().orEmpty().startsWith("Couldn't delete") }
        assertEquals(1, shown)
        assertEquals(2, db.count("sms", "address = '+919811111111'"))
    }

    @Test fun markingAChatReadInTheInboxClearsItsNotification() {
        start(bin = false)
        Notifications.showIncoming(context, "+919811111111", "Call me", friendThread)
        vm.markRead(listOf(friendThread))
        waitUntil { shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.isEmpty() }
        waitUntil { db.count("sms", "thread_id = $friendThread AND read = 0") == 0 }
    }

    @Test fun oneRecipientGoesAsSmsAndAGroupAsMms() {
        start(bin = false)
        vm.send("+919811111111", "Yes, home now", subId = null)
        waitUntil { RecordingSmsManager.texts.size == 1 }
        vm.send("+919811111111, +919822222222", "Dinner at 8?", subId = null)
        waitUntil { RecordingSmsManager.mms.size == 1 }
        assertEquals(1, db.count("sms", "type = ${Telephony.Sms.MESSAGE_TYPE_OUTBOX}"))
        assertEquals(1, db.count("pdu"))
    }

    @Test fun deletingAChatMovesItToRecentlyDeletedAndUndoBringsItBack() {
        start(bin = true)
        val before = db.rows("sms", "address = '+919811111111'", orderBy = "date").map { it["body"] to it["date"] }
        var moved = -1
        vm.deleteThreads(listOf(friendThread)) { moved = it }
        waitUntil { moved == 1 }
        assertEquals(0, db.count("sms", "address = '+919811111111'"))
        waitUntil { vm.deleted.value.size == 1 }
        assertEquals(2, vm.deleted.value.single().messages)

        vm.undoDelete()
        waitUntil { db.count("sms", "address = '+919811111111'") == 2 }
        waitUntil { vm.deleted.value.isEmpty() }
        // The messages come back with their original text and times.
        assertEquals(before, db.rows("sms", "address = '+919811111111'", orderBy = "date").map { it["body"] to it["date"] })
    }

    @Test fun withoutRecentlyDeletedADeleteIsForGood() {
        start(bin = false)
        var called = false
        vm.deleteThreads(listOf(friendThread)) { called = true }
        waitUntil { db.count("sms", "address = '+919811111111'") == 0 }
        vm.undoDelete()
        // Nothing should come back; give a wrongly started restore time to land before checking.
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, db.count("sms", "address = '+919811111111'"))
        assertEquals(1, db.count("sms"))
        assertTrue("no 'moved to Recently deleted' snackbar", !called)
    }

    @Test fun deletingOneMessageInAnOpenChatKeepsTheRest() {
        start(bin = true)
        vm.open(friendThread)
        waitUntil { vm.messages.value.size == 2 }
        vm.deleteMessages(vm.messages.value.filter { it.body == "Call me" })
        waitUntil { vm.messages.value.map { it.body } == listOf("Are you home?") }
        assertEquals(listOf("Are you home?"), db.rows("sms", "address = '+919811111111'").map { it["body"] })
        waitUntil { vm.deleted.value.size == 1 }

        vm.restoreDeleted(listOf(vm.deleted.value.single().batch))
        waitUntil { db.count("sms", "address = '+919811111111'") == 2 }
    }

    @Test fun emptyingRecentlyDeletedRemovesItForGood() {
        start(bin = true)
        vm.deleteThreads(listOf(friendThread))
        waitUntil { vm.deleted.value.size == 1 }
        vm.emptyDeleted()
        waitUntil { vm.deleted.value.isEmpty() }
        assertEquals(0, db.count("sms", "address = '+919811111111'"))
    }

    @Test fun markReadClearsUnread() {
        start(bin = false)
        vm.markRead(listOf(friendThread))
        waitUntil { db.count("sms", "read = 0") == 1 }
    }

    @Test fun aNewSmsShowsUpWithoutAskingForAReload() {
        start(bin = false)
        MessageStore(context).insertIncoming("+919833333333", "New chat", 4_000, null)
        waitUntil { vm.conversations.value?.size == 3 }
    }

    @Test fun movingAChatToAnotherTabCanBeUndone() {
        start(bin = false)
        val chat = vm.conversations.value!!.single { it.category == Category.PERSONAL }
        vm.moveToCategory(listOf(chat), Category.PROMOTIONS)
        waitUntil { vm.conversations.value!!.single { it.threadId == chat.threadId }.category == Category.PROMOTIONS }
        assertTrue(vm.conversations.value!!.single { it.threadId == chat.threadId }.overridden)
        vm.undoMove()
        waitUntil { vm.conversations.value!!.single { it.threadId == chat.threadId }.category == Category.PERSONAL }
    }

    @Test fun reportingSpamHidesTheChatSilencesItAndCanBeUndone() {
        start(bin = false)
        Notifications.showIncoming(context, "+919811111111", "Call me", friendThread)
        vm.reportSpam(listOf("+919811111111"), listOf(friendThread))
        assertTrue(shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.isEmpty())
        waitUntil { vm.conversations.value!!.single { it.threadId == friendThread }.isSpam }
        vm.undoSpam()
        waitUntil { !vm.conversations.value!!.single { it.threadId == friendThread }.isSpam }
        vm.markNotSpam(listOf("+919811111111"))
        waitUntil { app.sandesh.data.SpamFilter.get(context).verdict("+919811111111", "anything") == null }
    }

    @Test fun aFailedMessageCanBeSentAgainAndMovesToTheEnd() {
        start(bin = false)
        RecordingSmsManager.refuse = true
        vm.send("+919811111111", "Yes, home now", subId = 1)
        waitUntil { db.count("sms", "type = ${Telephony.Sms.MESSAGE_TYPE_FAILED}") == 1 }
        vm.open(friendThread)
        waitUntil { vm.messages.value.size == 3 }
        val failed = vm.messages.value.last()
        assertTrue(failed.isFailed)

        RecordingSmsManager.refuse = false
        vm.resend("+919811111111", failed, subId = 2)
        waitUntil { vm.messages.value.size == 3 && vm.messages.value.last().type == Telephony.Sms.MESSAGE_TYPE_OUTBOX }
        assertEquals("Yes, home now", vm.messages.value.last().body)
        assertEquals("from the SIM picked now", 2, RecordingSmsManager.texts.single().subId)
        // The index ends up without the old one too: search finds the message once.
        waitUntil { MessageStore(context).conversations(); MessageStore(context).searchMessages("home now").size == 1 }
    }

    @Test fun onlyAFailedMessageCanBeSentAgain() {
        start(bin = false)
        vm.open(friendThread)
        waitUntil { vm.messages.value.size == 2 }
        vm.messages.value.forEach { vm.resend("+919811111111", it, subId = null) }
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(RecordingSmsManager.texts.isEmpty())
        assertEquals(3, db.count("sms"))
    }

    @Test fun deletingAChatTakesItsDraftAndUndoBringsBothBack() {
        start(bin = true)
        val drafts = app.sandesh.data.Drafts.get(context)
        drafts.save("+919811111111", "Reaching by")
        drafts.save("+919822222222", "Someone else's")
        vm.deleteThreads(listOf(friendThread))
        waitUntil { drafts.of("+919811111111") == null }
        assertEquals("Someone else's", drafts.of("+919822222222"))
        vm.undoDelete()
        waitUntil { drafts.of("+919811111111") == "Reaching by" }
        waitUntil { db.count("sms", "address = '+919811111111'") == 2 }
    }

    @Test fun undoBringsBackItsOwnChatsDraftWhateverWasDeletedSince() {
        start(bin = true)
        val bank = db.threadFor(listOf("AX-HDFCBK"))
        val drafts = app.sandesh.data.Drafts.get(context)
        drafts.save("+919811111111", "Reaching by")
        drafts.save("AX-HDFCBK", "Another chat's")
        vm.deleteThreads(listOf(friendThread))
        waitUntil { drafts.of("+919811111111") == null }
        vm.delete(bank) // from inside the chat, which offers no Undo
        waitUntil { drafts.of("AX-HDFCBK") == null }
        vm.undoDelete()
        waitUntil { drafts.of("+919811111111") == "Reaching by" }
        assertEquals(null, drafts.of("AX-HDFCBK"))
    }

    @Test fun aChatThatCannotComeBackDoesNotBringItsDraft() {
        start(bin = true)
        val drafts = app.sandesh.data.Drafts.get(context)
        drafts.save("+919811111111", "Reaching by")
        vm.deleteThreads(listOf(friendThread))
        waitUntil { drafts.of("+919811111111") == null }
        waitUntil { vm.deleted.value.isNotEmpty() }
        vm.emptyDeleted()
        waitUntil { vm.deleted.value.isEmpty() }
        vm.undoDelete()
        waitUntil { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() == "Couldn't put that back" }
        assertEquals(null, drafts.of("+919811111111"))
    }

    @Test fun wordsSentWithAPhotoThatCannotBeReadComeBack() {
        start(bin = false)
        vm.send("+919811111111", "See you at 7", subId = null, image = android.net.Uri.parse("content://nowhere/photo"))
        waitUntil { vm.unsent.value?.text == "See you at 7" }
        waitUntil { app.sandesh.data.Drafts.get(context).of("+919811111111") == "See you at 7" }
        assertEquals(0, db.count("pdu"))
        // Never shown, and then the chat goes: they must not turn up in a later chat with the same person.
        vm.deleteThreads(listOf(friendThread))
        waitUntil { vm.unsent.value == null }
    }

    @Test fun searchFindsEveryMatchingMessage() {
        start(bin = false)
        vm.search("call")
        waitUntil { vm.found.value.map { it.body } == listOf("Call me") }
        vm.search(" ")
        waitUntil { vm.found.value.isEmpty() }
    }

    @Test fun blockingASenderRemovesTheirChat() {
        val blocked = app.sandesh.testing.FakeBlockedNumbersProvider.install()
        start(bin = false)
        val drafts = app.sandesh.data.Drafts.get(context)
        drafts.save("+919811111111", "Reaching by")
        vm.block("+919811111111", friendThread)
        waitUntil { drafts.of("+919811111111") == null }
        waitUntil { db.count("sms", "address = '+919811111111'") == 0 }
        assertEquals(setOf("+919811111111"), blocked.blocked)
    }

    @Test fun blockingABusinessHidesItsOtherSenderIdAndUnblockingBringsItBack() = blockABusiness(bin = false)

    @Test fun aBlockedBusinesssChatWaitsInRecentlyDeleted() {
        blockABusiness(bin = true)
        waitUntil { vm.deleted.value.map { it.address } == listOf("AX-HDFCBK") }
    }

    private fun blockABusiness(bin: Boolean) {
        app.sandesh.testing.FakeBlockedNumbersProvider.install()
        val store = MessageStore(context)
        start(bin)
        store.insertIncoming("VM-HDFCBK", "Mega sale! Flat 50% off on gold loans. Apply now.", 4_000, null)
        vm.reload()
        fun chat(address: String) = vm.conversations.value?.firstOrNull { it.address == address }
        waitUntil { chat("VM-HDFCBK")?.isSpam == false && chat("AX-HDFCBK") != null }
        vm.block("AX-HDFCBK", store.threadIdFor("AX-HDFCBK"))
        waitUntil { db.count("sms", "address = 'AX-HDFCBK'") == 0 && chat("VM-HDFCBK")?.isSpam == true }
        waitUntil { chat("AX-HDFCBK") == null }
        vm.unblockBusiness("AX-HDFCBK")
        waitUntil { chat("VM-HDFCBK")?.isSpam == false }
    }
}

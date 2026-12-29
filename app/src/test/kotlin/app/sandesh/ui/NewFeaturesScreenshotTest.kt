package app.sandesh.ui

import android.content.ComponentName
import android.provider.Telephony
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import app.sandesh.Screen
import app.sandesh.core.Bill
import app.sandesh.core.Category
import app.sandesh.core.TripParser
import app.sandesh.core.Upcoming
import app.sandesh.data.Contacts
import app.sandesh.data.Conversation
import app.sandesh.data.Message
import app.sandesh.data.starKey
import app.sandesh.settings.Prefs
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

/** Upcoming, Spam, search with starred messages: light and dark, to app/build/outputs/roborazzi/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class NewFeaturesScreenshotTest {
    private val now = System.currentTimeMillis()
    private val today = LocalDate.now()
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour

    @Before fun setUp() {
        Contacts.preload(SampleData.names)
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        listOf("light" to "+notnight", "dark" to "+night").forEach { (mode, q) ->
            RuntimeEnvironment.setQualifiers(q)
            captureRoboImage("build/outputs/roborazzi/$name-$mode.png") {
                SandeshTheme(Prefs.inMemory().apply { updateDynamicColor(false) }) { content() }
            }
        }
    }

    private fun fmt(d: LocalDate, p: String) = d.format(java.time.format.DateTimeFormatter.ofPattern(p, java.util.Locale.ENGLISH))

    private val upcoming: UpcomingData by lazy {
        fun seen(sender: String, body: String, ago: Long, thread: Long) =
            Upcoming.Sighting(TripParser.parse(sender, body, today)!!, now - ago, today, thread)
        val trainDay = today.plusDays(11)
        val flightDay = today.plusDays(4)
        val trips = Upcoming.collect(
            listOf(
                seen("AD-IRCTCI-S", "PNR:4521367890,TRN:12627,DOJ:${fmt(trainDay, "dd-MM-yy")},3A,SBC-NDLS,DP:19:20,P1-B2,24,P2-B2,25", 2 * day, 40),
                seen("JM-INDIGO-S", "Booking confirmed! IndiGo PNR: X7YB2K. 6E 2134 HYD-BLR, ${fmt(flightDay, "d MMM yyyy")}, 06:15.", 1 * day, 41),
                seen("AX-AMAZON-S", "Out for delivery: Your package with Boat Airdopes 141 will be delivered today by 9 PM.", 1 * hour, 42),
                seen("VM-FLPKRT-S", "Your Flipkart order for Philips Trimmer with Order ID OD123456789012345 has been shipped and will be delivered by ${fmt(today.plusDays(3), "EEE, MMM dd")}.", 5 * hour, 43),
            ),
            today,
        )
        val bill = Bill("CARD|HDFC Bank|1234", "HDFC Bank", "1234", 12345.0, today.plusDays(2), now - 10 * day)
        UpcomingData(listOf(bill), trips)
    }

    @Test fun upcoming() = shot("upcoming") {
        UpcomingScreen(upcoming, showAmounts = true, onOpenThread = {}, onOpenBill = {}, bottomBar = { HomeNavigationBar(Screen.Upcoming, showUpcoming = true) {} }, today = today)
    }

    @Test fun upcomingEmpty() = shot("upcoming-empty") {
        UpcomingScreen(UpcomingData(emptyList(), emptyList()), showAmounts = false, onOpenThread = {}, onOpenBill = {}, bottomBar = { HomeNavigationBar(Screen.Upcoming, showUpcoming = true) {} })
    }

    private val spam = listOf(
        Conversation(50, "+918765432109", "Dear Consumer, your electricity power will be disconnected tonight at 9.30 pm. Please immediately contact our officer 9876543210", now - 40 * min, 1, Category.PERSONAL, spamReason = "Threatens to cut your electricity"),
        Conversation(51, "+919812345678", "Your SBI YONO account will be blocked today. Update your PAN card: http://sbi-kyc-update.xyz/login", now - 5 * hour, 0, Category.PERSONAL, spamReason = "Warns your account or KYC will be blocked"),
        Conversation(52, "+917000011111", "Congratulations! You have won Rs 25,00,000 in KBC lucky draw. To claim WhatsApp 9123456789", now - 2 * day, 0, Category.PERSONAL, spamReason = "Says you won a prize or reward"),
    )

    @Test fun spamFolder() = shot("spam") { SpamScreen(spam, {}, {}, {}, {}) }

    @Test fun inboxWithSpamChip() = shot("inbox-spam-chip") {
        ConversationListScreen(SampleData.conversations + spam, null, {}, {}, {}, { HomeNavigationBar(Screen.Inbox, showUpcoming = true) {} })
    }

    private fun msg(id: Long, thread: Long, address: String, body: String, ago: Long, incoming: Boolean = true) = Message(
        id, thread, address, body, now - ago,
        if (incoming) Telephony.Sms.MESSAGE_TYPE_INBOX else Telephony.Sms.MESSAGE_TYPE_SENT, -1, true,
    )

    private val found = listOf(
        msg(101, 2, "+919845012345", "The plumber's number is 98450 77777, he will come on Tuesday morning to fix the kitchen tap.", 3 * day),
        msg(102, 1, "+919876543210", "Appa, the new plumber is good. Ask him to check the bathroom also.", 12 * day),
        msg(103, 5, "+917702233445", "Our clinic plumber recommendation: Sri Sai Services, 080 2345 6789", 40 * day),
    )
    private val starred = listOf(
        msg(201, 5, "+917702233445", "Next check-up on 12 January at 10:30 AM. Please bring your old reports and fasting sugar test.", 2 * day),
        msg(202, 2, "+919845012345", "LIC policy number 512345678, premium due every March. Agent: Srinivas 98490 12345.", 20 * day),
        msg(203, 1, "+919876543210", "Wi-Fi password: Lakshmi@2026", 45 * day),
    )

    @Test fun searchMessages() = shot("search-messages") {
        ConversationListScreen(SampleData.conversations, null, {}, {}, {}, found = found, starred = starred.take(1), initialQuery = "plumber", newSearch = true)
    }

    @Test fun searchAmount() = shot("search-amount") {
        val hits = listOf(
            msg(111, 7, "AD-HDFCBK-S", "Rs.45,000.00 debited from A/c XX1234 on 12-12-26 by NEFT. Avl bal Rs.1,45,000.00", 3 * day),
            msg(112, 2, "+919845012345", "I have sent 45000 for the school fees.", 12 * day),
        )
        ConversationListScreen(SampleData.conversations, null, {}, {}, {}, found = hits, initialQuery = "45000", newSearch = true)
    }

    @Test fun searchStarred() = shot("search-starred") {
        ConversationListScreen(SampleData.conversations, null, {}, {}, {}, starred = starred, initialQuery = "", newSearch = true)
    }

    @Test fun conversationStarred() = shot("conversation-starred") {
        ConversationScreen(
            "+919876543210", SampleData.messages, "", {}, { _, _, _ -> }, {}, {},
            starred = setOf(SampleData.messages[0].starKey, SampleData.messages[3].starKey),
        )
    }

    @Test fun conversationStarSelecting() = shot("conversation-star-selecting") {
        ConversationScreen("+919876543210", SampleData.messages, "", {}, { _, _, _ -> }, {}, {}, initialSelection = setOf("s4"), starred = emptySet())
    }

    @Test fun settingsNewRows() = shot("settings-new") {
        SettingsScreen(Prefs.allFeatures(), true, emptyList(), "0.7.0") { HomeNavigationBar(Screen.Settings, showUpcoming = true) {} }
    }

    // v0.9.0: pinned chats, the press-and-hold tip and Mark all read.
    @Test fun inboxPinnedWithTip() = shot("inbox-pinned-tip") {
        ConversationListScreen(SampleData.conversations, null, {}, {}, {}, { HomeNavigationBar(Screen.Inbox, showUpcoming = true) {} },
            pinned = setOf(5L), longPressTip = true, markAllRead = true)
    }

    @Test fun inboxPinned() = shot("inbox-pinned") {
        ConversationListScreen(SampleData.conversations, null, {}, {}, {}, { HomeNavigationBar(Screen.Inbox, showUpcoming = true) {} },
            pinned = setOf(5L, 6L), markAllRead = true)
    }

    @Test fun inboxSelectingPin() = shot("inbox-selecting-pin") {
        ConversationListScreen(SampleData.conversations, null, {}, {}, {}, { HomeNavigationBar(Screen.Inbox, showUpcoming = true) {} },
            pinned = emptySet(), initialSelection = setOf(5L))
    }

    // Option B: four fixed tabs, at Normal and Extra large text, with Spam in the search bar.
    @Test fun inboxFixedTabs() = shot("inbox-fixed-tabs") {
        ConversationListScreen(SampleData.conversations + spam, null, {}, {}, {}, { HomeNavigationBar(Screen.Inbox, showUpcoming = true) {} },
            spamSeenAt = now, tabStyle = TabStyle.FIXED)
    }

    @Test fun inboxFixedTabsExtraLarge() = listOf("light" to "+notnight").forEach { (mode, q) ->
        RuntimeEnvironment.setQualifiers(q)
        captureRoboImage("build/outputs/roborazzi/inbox-fixed-tabs-xl-$mode.png") {
            SandeshTheme(Prefs.inMemory().apply { updateDynamicColor(false); updateTextSize(app.sandesh.settings.TextSize.EXTRA_LARGE) }) {
                ConversationListScreen(SampleData.conversations + spam, null, {}, {}, {}, { HomeNavigationBar(Screen.Inbox, showUpcoming = true) {} },
                    spamSeenAt = now, tabStyle = TabStyle.FIXED)
            }
        }
    }

    private val deleted = listOf(
        app.sandesh.data.DeletedChat(1, "+919876543210", "Ok, see you at 7 then. I'll bring the keys.", 14, now - 2 * hour, Category.PERSONAL),
        app.sandesh.data.DeletedChat(2, "JD-AMAZON-S", "Your order of Prestige pressure cooker has been delivered.", 3, now - 4 * day, Category.PROMOTIONS),
        app.sandesh.data.DeletedChat(3, "AX-HDFCBK-S", "Rs.2,450.00 debited from A/c XX1234 to VPA swiggy@icici", 1, now - 28 * day, Category.TRANSACTIONS),
    )

    @Test fun recentlyDeleted() = shot("recently-deleted") { RecentlyDeletedScreen(deleted, {}, {}, {}, {}, now = now) }

    @Test fun recentlyDeletedEmpty() = shot("recently-deleted-empty") { RecentlyDeletedScreen(emptyList(), {}, {}, {}, {}) }
}

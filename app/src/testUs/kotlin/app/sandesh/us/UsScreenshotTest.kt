package app.sandesh.us

import android.content.ComponentName
import android.provider.Telephony
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import app.sandesh.Screen
import app.sandesh.core.Category
import app.sandesh.core.Classifier
import app.sandesh.core.SpamDetector
import app.sandesh.data.Contacts
import app.sandesh.data.Conversation
import app.sandesh.data.Message
import app.sandesh.settings.Prefs
import app.sandesh.settings.TextSize
import app.sandesh.ui.ConversationListScreen
import app.sandesh.ui.ConversationScreen
import app.sandesh.ui.HomeNavigationBar
import app.sandesh.ui.SandeshTheme
import app.sandesh.ui.SettingsScreen
import app.sandesh.ui.SetupScreen
import app.sandesh.ui.SpamScreen
import app.sandesh.ui.TabStyle
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The US edition's screens. Tabs and spam labels come from the real rules, not from the sample.
 * Companies and numbers are made up, so store images never show a real one.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class UsScreenshotTest {
    private val now = System.currentTimeMillis()
    private val min = 60_000L

    private val names = mapOf(
        "+12065550147" to "Maya", "+13125550188" to "Dad", "+14155550122" to "Chris Nolan",
        "70101" to "Harbor Bank", "70102" to "Lakeside Credit Union", "70103" to "Threadly", "70104" to "Corner Pharmacy", "70105" to "Northstar Energy",
        "70106" to "Bean & Leaf", "70107" to "Shoply",
    )

    private fun chat(id: Long, from: String, body: String, minutesAgo: Long, unread: Int = 0) = Conversation(
        id, from, body, now - minutesAgo * min, unread, Classifier.classify(from, body),
        spamReason = if (from in names) null else SpamDetector.check(from, body)?.reason, name = names[from],
    )

    private val chats = listOf(
        chat(1, "+12065550147", "Dinner at 7? I'll grab the tacos 🌮", 4, 2),
        chat(2, "+13125550188", "Landed! Waiting at baggage claim.", 38),
        chat(3, "70104", "Corner Pharmacy: Your prescription is ready for pickup at 100 Main St.", 95, 1),
        chat(4, "+14155550122", "Can you send me the address again?", 300),
        chat(10, "70101", "Harbor Bank: You made a $42.50 purchase at BEAN & LEAF with card ending 1234.", 12, 1),
        chat(11, "70102", "Lakeside Credit Union: Your direct deposit of $1,980.00 posted to account ending 4417.", 200),
        chat(12, "70105", "Northstar Energy: Your bill of $84.12 is due 01/05. AutoPay is on.", 1500),
        chat(20, "70101", "Harbor Bank: Your one-time code is 482913. We'll never call you to ask for it.", 2, 1),
        chat(21, "70107", "731 204 is your Shoply verification code.", 90),
        chat(30, "70103", "Threadly: 30% off ends tonight! Shop now threadly.example.com Reply STOP to opt out", 55, 1),
        chat(31, "70106", "Bean & Leaf: Happy Hour today 2-7pm. Half off cold drinks! Reply STOP to opt out", 400),
        chat(40, "+16465550134", "FINAL NOTICE: your vehicle has an unpaid toll of $4.15. Pay today to avoid a $45 penalty: https://toll-bill.example.top", 20, 1),
        chat(41, "+18085550166", "Your package is held due to an incomplete address. Update within 12 hours: https://parcel-help.example.info", 170, 1),
        chat(42, "+17025550199", "Hi, I'm Emma, a recruiter. Remote part-time job, $200-$500 per day. Reply YES if interested", 600, 1),
    )

    @Before fun setUp() {
        Contacts.preload(names)
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    private fun shot(name: String, prefs: Prefs = Prefs.inMemory().apply { updateDynamicColor(false) }, content: @Composable () -> Unit) {
        listOf("light" to "+notnight", "dark" to "+night").forEach { (mode, q) ->
            RuntimeEnvironment.setQualifiers(q)
            captureRoboImage("build/outputs/roborazzi/us-$name-$mode.png") { SandeshTheme(prefs) { content() } }
        }
    }

    @Composable private fun Inbox(tab: Category) = ConversationListScreen(
        chats, null, {}, {}, {}, { HomeNavigationBar(Screen.Inbox) {} }, initialTab = tab, tabStyle = TabStyle.FIXED,
    )

    @Test fun personal() = shot("inbox") { Inbox(Category.PERSONAL) }
    @Test fun bank() = shot("inbox-bank") { Inbox(Category.TRANSACTIONS) }
    @Test fun codes() = shot("inbox-codes") { Inbox(Category.OTP) }
    @Test fun deals() = shot("inbox-deals") { Inbox(Category.PROMOTIONS) }
    @Test fun largeText() = shot("inbox-large-text", Prefs.inMemory().apply { updateDynamicColor(false); updateTextSize(TextSize.EXTRA_LARGE) }) { Inbox(Category.OTP) }
    @Test fun spam() = shot("spam") { SpamScreen(chats.filter { it.isSpam }, {}, {}, {}, {}) }
    @Test fun setup() = shot("setup") { SetupScreen {} }
    @Test @Config(qualifiers = "w411dp-h2600dp-xhdpi") fun settings() = shot("settings") {
        SettingsScreen(Prefs.inMemory(), true, emptyList(), "0.1.0") { HomeNavigationBar(Screen.Settings) {} }
    }
    @Test fun bankChat() = shot("conversation-bank") {
        val texts = listOf("Harbor Bank: You made a $42.50 purchase at BEAN & LEAF with card ending 1234. Questions? Call 800-555-0134", "Harbor Bank: Your one-time code is 482913. We'll never call you to ask for it.")
        ConversationScreen("70101", texts.mapIndexed { i, t ->
            Message(i + 1L, 10, "70101", t, now - (12 - i * 10) * min, Telephony.Sms.MESSAGE_TYPE_INBOX, -1, true)
        }, "", {}, { _, _, _ -> }, {}, {})
    }
}

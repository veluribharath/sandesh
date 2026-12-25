package app.sandesh.us

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.sandesh.BuildConfig
import app.sandesh.MainActivity
import app.sandesh.R
import app.sandesh.Screen
import app.sandesh.core.Category
import app.sandesh.core.Region
import app.sandesh.data.Contacts
import app.sandesh.data.MessageStore
import app.sandesh.notify.Notifications
import app.sandesh.settings.Feature
import app.sandesh.settings.Prefs
import app.sandesh.testing.FakeTelephonyProvider
import app.sandesh.testing.resetAppSingletons
import app.sandesh.ui.ConversationScreen
import app.sandesh.ui.HomeNavigationBar
import app.sandesh.ui.SandeshTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The US edition as installed: US rules from the first message, no Finance anywhere, scams out of the way. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UsEditionTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: FakeTelephonyProvider
    private lateinit var store: MessageStore

    private val compose = createComposeRule()
    @get:Rule val rule: TestRule = TestRule { base, d ->
        // The compose rule starts a plain activity, which has to be registered first.
        object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                shadowOf(context.packageManager).addActivityIfNotPresent(ComponentName(context, ComponentActivity::class.java))
                compose.apply(base, d).evaluate()
            }
        }
    }

    @Before fun setUp() {
        resetAppSingletons()
        db = FakeTelephonyProvider.install()
        store = MessageStore(context)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After fun tearDown() = db.shutdown()

    private val notifications get() = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    @Test fun startsWithUsRulesAsItsOwnApp() {
        assertEquals(Region.US, Region.current)
        assertTrue(BuildConfig.APPLICATION_ID.endsWith(".sandesh.us"))
        assertEquals("Sandesh US", context.getString(R.string.app_name))
        assertEquals("Codes", Category.OTP.label)
    }

    @Test fun incomingTextsLandInTheRightTabsAndScamsInSpam() {
        store.insertIncoming("+12065550147", "Running late, order me a coffee?", 1_000, 1)
        store.insertIncoming("24273", "Chase: You made a $42.50 transaction with AMAZON.COM with card ending 1234.", 2_000, 1)
        store.insertIncoming("22000", "G-482913 is your Google verification code.", 3_000, 1)
        store.insertIncoming("56457", "30% off ends tonight! Reply STOP to opt out", 4_000, 1)
        store.insertIncoming("+13125550188", "Unpaid toll of $4.15. Pay today to avoid late fees: https://toll-bill.top/a", 5_000, 1)

        val chats = store.conversations(forceFullSync = true).associateBy { it.address }
        assertEquals(Category.PERSONAL, chats.getValue("+12065550147").category)
        assertEquals(Category.TRANSACTIONS, chats.getValue("24273").category)
        assertNull("no rupee chip on a bank text", chats.getValue("24273").tx)
        assertEquals("Chase", chats.getValue("24273").name)
        assertEquals("(206) 555-0147", chats.getValue("+12065550147").name)
        assertEquals("482913", chats.getValue("22000").otp)
        assertEquals(Category.PROMOTIONS, chats.getValue("56457").category)
        assertEquals("Fake unpaid toll notice", chats.getValue("+13125550188").spamReason)
        assertEquals(1, chats.values.count { it.isSpam })
    }

    @Test fun numbersReadTheSameWithOrWithoutCountryCode() {
        listOf("+12065550147", "12065550147", "2065550147").forEach { assertEquals("(206) 555-0147", Contacts.displayName(context, it)) }
        assertFalse(Contacts.isSaved(context, "+12065550147"))
    }

    @Test fun anUnsavedNumberIsShownOnceInItsChat() {
        store.insertIncoming("+12065550147", "Hello", 1_000, 1)
        val chat = store.conversations(forceFullSync = true).single()
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) { ConversationScreen(chat.address, store.messages(chat.threadId), "", {}, { _, _, _ -> }, {}, {}) }
        }
        compose.onNodeWithText("(206) 555-0147").assertIsDisplayed()
        compose.onNodeWithText("+12065550147").assertDoesNotExist()
    }

    @Test fun nothingWakesUpForBills() {
        val receivers = context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_RECEIVERS).receivers.orEmpty()
        assertFalse(receivers.any { it.name.endsWith("BillReminderReceiver") })
    }

    @Test fun scamsMakeNoSoundAndCodesSayCode() {
        Notifications.showIncoming(context, "+13125550188", "Unpaid toll of $4.15. Pay today to avoid late fees: https://toll-bill.top/a", threadId = 1)
        assertTrue(notifications.isEmpty())

        Notifications.showIncoming(context, "22000", "G-482913 is your Google verification code.", threadId = 2)
        val n = notifications.single()
        assertEquals("Code 482913 · 22000", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Copy 482913", n.actions.first().title.toString())
        assertEquals("Code received", n.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }

    @Test fun indianOnlyFeaturesCannotBeTurnedOn() {
        val prefs = Prefs.allFeatures()
        assertFalse(prefs.isOn(Feature.UPCOMING))
        assertFalse(prefs.isOn(Feature.BILL_REMINDERS))
        assertTrue("spam checks start on", Prefs.inMemory().isOn(Feature.SPAM))
    }

    @Test fun thereIsNoFinanceTab() {
        compose.setContent { SandeshTheme(Prefs.inMemory()) { HomeNavigationBar(Screen.Inbox) {} } }
        compose.onNodeWithText("Messages").assertIsDisplayed()
        compose.onNodeWithText("Settings").assertIsDisplayed()
        compose.onNodeWithText("Finance").assertDoesNotExist()
    }

    @Test fun noBillReminderChannelIsCreated() {
        org.robolectric.Robolectric.buildActivity(MainActivity::class.java, Intent()).create()
        val ids = context.getSystemService(NotificationManager::class.java).notificationChannels.map { it.id }
        assertNotNull(ids.firstOrNull { it == "transactions" })
        assertFalse("bills" in ids)
    }
}

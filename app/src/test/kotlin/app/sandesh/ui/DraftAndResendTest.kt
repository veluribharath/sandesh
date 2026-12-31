package app.sandesh.ui

import android.content.ComponentName
import android.provider.Telephony
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.sandesh.Screen
import app.sandesh.data.Contacts
import app.sandesh.data.Message
import app.sandesh.settings.Prefs
import app.sandesh.settings.TextSize
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val person = "+919876543210"
private val failed = SampleData.messages.last().copy(type = Telephony.Sms.MESSAGE_TYPE_FAILED)
private val chat = SampleData.messages.dropLast(1) + failed

/** The message being written is reported as a draft, and "Send again" shows only where it can work. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class DraftAndResendTest {
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    @Before fun setUp() = Contacts.preload(SampleData.names)

    @Test fun typingIsReportedAndSendingIsNotAnEdit() {
        val typed = mutableListOf<String>()
        val sent = mutableListOf<String>()
        compose.setContent {
            ConversationScreen(person, chat, "Half", {}, { t, _, _ -> sent += t }, {}, {}, onTextChange = { typed += it })
        }
        compose.onNodeWithText("Half").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("X")
        assertEquals(1, typed.size)
        compose.onNodeWithContentDescription("Send").performClick()
        assertEquals(typed, sent)
        assertEquals("the emptied box is not an edit", 1, typed.size)
    }

    @Test fun sendAgainIsOnlyUnderTheFailedMessage() {
        val again = mutableListOf<Message>()
        compose.setContent {
            ConversationScreen(person, chat, "", {}, { _, _, _ -> }, {}, {}, onResend = { m, _ -> again += m })
        }
        compose.onNodeWithText("Send again").performClick() // one node, or this fails
        assertEquals(listOf(failed), again)
    }

    @Test fun unsentWordsGoBackIntoAnEmptyBoxOnly() {
        val unsent = androidx.compose.runtime.mutableStateOf<String?>(null)
        compose.setContent {
            ConversationScreen(person, chat, "", {}, { _, _, _ -> }, {}, {}, unsent = unsent.value, onUnsentShown = { unsent.value = null })
        }
        unsent.value = "See you at 7"
        compose.waitForIdle()
        compose.onNodeWithText("See you at 7").assertIsDisplayed()
        assertEquals(null, unsent.value)
        unsent.value = "Older words"
        compose.waitForIdle()
        compose.onNodeWithText("Older words").assertDoesNotExist()
    }

    @Test fun theInboxShowsADraftOnlyOnceTheChatIsRead() {
        val unread = androidx.compose.runtime.mutableStateOf(1)
        compose.setContent {
            val chats = SampleData.conversations.filter { it.address == person }.map { it.copy(unread = unread.value) }
            ConversationListScreen(chats, null, {}, {}, {}, draftOf = { "Bring the umbrella" })
        }
        compose.onNodeWithText("Bring the umbrella", substring = true).assertDoesNotExist()
        unread.value = 0
        compose.waitForIdle()
        compose.onNodeWithText("Bring the umbrella", substring = true).assertIsDisplayed()
    }

    @Test fun noSendAgainWhileSelecting() {
        compose.setContent {
            ConversationScreen(person, chat, "", {}, { _, _, _ -> }, {}, {}, initialSelection = setOf(failed.key), onResend = { _, _ -> })
        }
        compose.onNodeWithText("Send again").assertDoesNotExist()
    }
}

/** Pictures of a failed message and a draft; see [ScreenshotTest] for how to render them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class DraftAndResendScreenshotTest {
    @Before fun setUp() {
        Contacts.preload(SampleData.names)
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    private fun shot(name: String, prefs: Prefs = Prefs.inMemory().apply { updateDynamicColor(false) }, content: @androidx.compose.runtime.Composable () -> Unit) =
        listOf("light" to "+notnight", "dark" to "+night").forEach { (mode, q) ->
            RuntimeEnvironment.setQualifiers(q)
            captureRoboImage("build/outputs/roborazzi/$name-$mode.png") { SandeshTheme(prefs) { content() } }
        }

    private fun failedShot(name: String, prefs: Prefs) = shot(name, prefs) {
        ConversationScreen(person, chat, "", {}, { _, _, _ -> }, {}, {}, onResend = { _, _ -> })
    }

    @Test fun failedChat() = failedShot("conversation-failed", Prefs.inMemory().apply { updateDynamicColor(false) })

    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    @Test fun failedChatLargeText() =
        failedShot("conversation-failed-large-text", Prefs.inMemory().apply { updateDynamicColor(false); updateTextSize(TextSize.EXTRA_LARGE) })

    @Test fun inboxDraft() = shot("inbox-draft") {
        val read = SampleData.conversations.map { it.copy(unread = 0) }
        ConversationListScreen(read, null, {}, {}, {}, { HomeNavigationBar(Screen.Inbox) {} }, draftOf = { if (it == person) "Bring the umbrella, and also" else null })
    }
}

package app.sandesh.ui

import android.app.role.RoleManager
import android.content.Intent
import android.os.Looper
import android.provider.Telephony
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import app.sandesh.MainActivity
import app.sandesh.data.MessageStore
import app.sandesh.testing.FakeTelephonyProvider
import app.sandesh.testing.RecordingSmsManager
import app.sandesh.testing.resetAppSingletons
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The two bugs from the December end-to-end test, through the real app: a draft lost on Back, and no
 * way to resend. Keep it in this package: the screen tests must run after the storage and SMS ones,
 * whose background writes would otherwise stall Compose's test clock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [RecordingSmsManager::class], qualifiers = "w411dp-h914dp-xxhdpi")
class DraftAndResendFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: FakeTelephonyProvider
    private lateinit var app: ActivityScenario<MainActivity>

    @Before fun setUp() {
        resetAppSingletons()
        RecordingSmsManager.clear()
        shadowOf(context.getSystemService(RoleManager::class.java)).addHeldRole(RoleManager.ROLE_SMS)
        db = FakeTelephonyProvider.install()
        MessageStore(context).insertIncoming("+919811111111", "Are you home?", System.currentTimeMillis(), null)
        app = ActivityScenario.launch(Intent(context, MainActivity::class.java))
    }

    /**
     * Waits for the model's background work before the fake phone goes away: a state change landing
     * after the test's main thread is reset leaves Compose "busy" for every later test in this JVM.
     */
    @After fun tearDown() {
        lateinit var work: Job
        app.onActivity { work = ViewModelProvider(it)[InboxViewModel::class.java].viewModelScope.coroutineContext[Job]!! }
        app.close()
        val end = System.currentTimeMillis() + 10_000
        while (!work.isCompleted && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
        db.shutdown()
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun composer() = compose.onNode(hasSetTextAction())
    private fun written() = composer().fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text

    private fun openChat(row: String) {
        waitFor(row)
        compose.onNodeWithText(row, substring = true).performClick()
        waitFor("Text message".takeIf { row != "Draft: " } ?: "Are you home?")
    }

    @Test fun backKeepsTheDraftAndSendingClearsIt() {
        openChat("Are you home?")
        composer().performTextInput("Reaching by 8")
        compose.onNodeWithContentDescription("Back").performClick()
        openChat("Draft: ") // the inbox says so
        assertEquals("Reaching by 8", written())

        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitUntil(10_000) { RecordingSmsManager.texts.size == 1 }
        assertEquals("Reaching by 8", RecordingSmsManager.texts.single().parts.single())
        compose.onNodeWithContentDescription("Back").performClick()
        openChat("Reaching by 8")
        assertEquals("", written())
    }

    @Test fun aLinkBringsItsTextToTheChatThatIsAlreadyOpen() {
        openChat("Are you home?")
        composer().performTextInput("Mine")
        app.onActivity {
            val started = it.intent
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(
                it, Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("sms:+919811111111?body=Confirm%20order")),
            )
            it.intent = started // ActivityScenario finds its activity by this, and waits for ever otherwise
        }
        waitFor("Confirm order")
        assertEquals("Confirm order", written())
        compose.onNodeWithContentDescription("Back").performClick()
        openChat("Draft: ") // the user's own words are still kept
        assertEquals("Mine", written())
    }

    @Test fun aFailedMessageGoesOutOnSendAgain() {
        RecordingSmsManager.refuse = true
        openChat("Are you home?")
        composer().performTextInput("Yes")
        compose.onNodeWithContentDescription("Send").performClick()
        waitFor("Send again")
        RecordingSmsManager.refuse = false
        compose.onNodeWithText("Send again").performClick()
        waitFor("Sending…")
        compose.onNodeWithText("Send again").assertDoesNotExist()
        assertEquals("Yes", RecordingSmsManager.texts.single().parts.single())
        assertEquals(1, db.count("sms", "type = ${Telephony.Sms.MESSAGE_TYPE_OUTBOX}"))
        assertEquals(2, db.count("sms"))
    }
}

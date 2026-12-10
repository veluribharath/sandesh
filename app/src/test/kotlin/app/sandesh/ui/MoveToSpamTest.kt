package app.sandesh.ui

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.sandesh.Screen
import app.sandesh.core.Category
import app.sandesh.data.Contacts
import app.sandesh.data.Conversation
import app.sandesh.data.SpamFilter
import app.sandesh.settings.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** "Move to spam" from the inbox, with Undo, and the user's word winning even with detection off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class MoveToSpamTest {
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            Contacts.preload(SampleData.names)
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun movedSenderIsSpamEvenWithDetectionOffAndUndoPutsItBack() {
        val filter = SpamFilter.get(context)
        val sender = "+91 98765 00001"
        assertNull(filter.verdict(sender, "hello"))
        val before = filter.marks(listOf(sender))
        filter.report(listOf(sender))
        assertEquals(SpamFilter.REPORTED_REASON, filter.verdict("9876500001", "hello")?.reason)
        filter.restore(before)
        assertNull(filter.verdict(sender, "hello"))
    }

    @Test fun undoingNotSpamRestoresTheReport() {
        val filter = SpamFilter.get(context)
        val sender = "AD-SCAMMY"
        filter.report(listOf(sender))
        val before = filter.marks(listOf(sender))
        filter.markNotSpam(listOf(sender))
        assertNull(filter.verdict(sender, "win a prize"))
        filter.restore(before)
        assertNotNull(filter.verdict(sender, "win a prize"))
        filter.restore(mapOf(SpamFilter.normalize(sender) to SpamFilter.Mark.NONE))
    }

    @Test fun selectionBarMovesToSpamWithUndo() {
        var moved: List<Conversation>? = null
        var undone = false
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) {
                ConversationListScreen(
                    SampleData.conversations, null, {}, {}, {}, initialSelection = setOf(5L),
                    onMoveToSpam = { moved = it }, onUndoSpam = { undone = true },
                )
            }
        }
        compose.onNodeWithContentDescription("Move to spam").performClick()
        assertEquals(listOf(5L), moved?.map { it.threadId })
        compose.onNodeWithText("Chat moved to Spam").assertExists()
        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        assertTrue(undone)
    }

    @Test fun moveDialogOffersSpam() {
        var moved: List<Conversation>? = null
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) {
                ConversationListScreen(
                    SampleData.conversations, null, {}, {}, {}, initialSelection = setOf(5L), initialPicker = true,
                    onMoveToSpam = { moved = it },
                )
            }
        }
        compose.onNodeWithText("Spam").performClick()
        assertEquals(listOf(5L), moved?.map { it.threadId })
    }

    @Test fun groupChatsCantBeMovedToSpam() {
        val group = Conversation(77, "+919876500001,+919876500002", "hi all", System.currentTimeMillis(), 0, Category.PERSONAL)
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) {
                ConversationListScreen(SampleData.conversations + group, null, {}, {}, {}, initialSelection = setOf(77L), onMoveToSpam = {})
            }
        }
        compose.onNodeWithContentDescription("Move to spam").assertDoesNotExist()
    }
}

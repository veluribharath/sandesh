package app.sandesh.ui

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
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

    /** The filter is one per process: put back whatever a test changed, even when it fails. */
    private fun <T> withFilter(block: (SpamFilter) -> T): T {
        val filter = SpamFilter.get(context)
        return try { block(filter) } finally {
            filter.restore(listOf("+91 98765 00001", "+91 98765 00002", "AD-SCAMMY", "AX-BFLFIN-P").associateWith { SpamFilter.Mark.NONE })
        }
    }

    @Test fun movedSenderIsSpamEvenWithDetectionOffAndUndoPutsItBack() = withFilter { filter ->
        val sender = "+91 98765 00001"
        assertNull(filter.verdict(sender, "hello"))
        val before = filter.report(listOf(sender))
        assertEquals(SpamFilter.REPORTED_REASON, filter.verdict("9876500001", "hello")?.reason)
        filter.restore(before)
        assertNull(filter.verdict(sender, "hello"))
    }

    @Test fun undoingNotSpamRestoresTheReport() = withFilter { filter ->
        val sender = "AD-SCAMMY"
        filter.report(listOf(sender))
        val before = filter.markNotSpam(listOf(sender))
        assertNull(filter.verdict(sender, "win a prize"))
        filter.restore(before)
        assertNotNull(filter.verdict(sender, "win a prize"))
    }

    /** A member moved to Spam doesn't take their groups along, and a group can't be marked at all. */
    @Test fun groupsAreNeverSpam() = withFilter { filter ->
        val group = "+919876500001, +919876500002"
        filter.report(listOf("+91 98765 00002"))
        assertNull(filter.verdict(group, "hi"))
        assertTrue(filter.markNotSpam(listOf(group)).isEmpty())
        assertNotNull(filter.verdict("+91 98765 00002", "hi"))
    }

    /** Businesses rotate operator prefixes; the next text from the same header still goes to Spam. */
    @Test fun sameBusinessThroughAnotherOperatorStaysInSpam() = withFilter { filter ->
        filter.report(listOf("AX-BFLFIN-P"))
        assertNotNull(filter.verdict("VM-BFLFIN-T", "Pre-approved loan"))
        filter.markNotSpam(listOf("JD-BFLFIN-S"))
        assertNull(filter.verdict("AX-BFLFIN-P", "Pre-approved loan"))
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
        val group = Conversation(77, "+919876500001, +919876500002", "hi all", System.currentTimeMillis(), 0, Category.PERSONAL)
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) {
                ConversationListScreen(SampleData.conversations + group, null, {}, {}, {}, initialSelection = setOf(77L), onMoveToSpam = {})
            }
        }
        compose.onNodeWithContentDescription("Move to spam").assertDoesNotExist()
    }

    /** Unread chats you moved yourself don't bring up the "spam hidden" banner. */
    @Test fun movedUnreadChatDoesNotRaiseTheBanner() {
        val moved = SampleData.conversations.first().copy(unread = 2, date = System.currentTimeMillis(), spamReason = SpamFilter.REPORTED_REASON)
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) {
                ConversationListScreen(listOf(moved) + SampleData.conversations.drop(1), null, {}, {}, {})
            }
        }
        compose.onNodeWithText("looks like a scam", substring = true).assertDoesNotExist()
    }

    /** Nor does a business you blocked: its unread adverts wait in Spam unannounced. */
    @Test fun blockedBusinessDoesNotRaiseTheBanner() {
        val spam = SampleData.conversations.first().copy(unread = 2, date = System.currentTimeMillis(), spamReason = SpamFilter.BLOCKED_REASON)
        var chats by androidx.compose.runtime.mutableStateOf(listOf(spam))
        compose.setContent { SandeshTheme(Prefs.inMemory()) { ConversationListScreen(chats, null, {}, {}, {}) } }
        compose.onNodeWithText("looks like a scam", substring = true).assertDoesNotExist()
        chats = listOf(spam.copy(spamReason = "Has a suspicious link"))
        compose.waitForIdle()
        compose.onNodeWithText("looks like a scam", substring = true).assertExists()
    }

    /** Five actions with pins on, on a small phone with big text: the title must still read. */
    @Test fun crowdedSelectionBar() {
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xxhdpi")
        RuntimeEnvironment.setFontScale(1.3f)
        compose.setContent {
            SandeshTheme(Prefs.inMemory().apply { updateDynamicColor(false) }) {
                ConversationListScreen(SampleData.conversations, null, {}, {}, {}, initialSelection = setOf(5L, 6L), pinned = emptySet(), onMoveToSpam = {})
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/spam-selection-360dp-large-text.png")
    }
}

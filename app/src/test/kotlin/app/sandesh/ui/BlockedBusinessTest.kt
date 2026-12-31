package app.sandesh.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToNodeAction
import app.sandesh.settings.Prefs
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Blocking a business says what still arrives, and there is a way back in the chat and in Settings. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class BlockedBusinessTest {
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    private fun chat(address: String, blocked: Boolean = false, onUnblock: () -> Unit = {}) = compose.setContent {
        SandeshTheme(Prefs.inMemory().apply { updateDynamicColor(false) }) {
            ConversationScreen(address, emptyList(), "", {}, { _, _, _ -> }, {}, {}, isBlocked = blocked, onUnblock = onUnblock, deleteToBin = true)
        }
    }

    @Test fun blockingABusinessExplainsWhatStillArrives() {
        chat("AD-HDFCBK-S")
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Block").performClick()
        compose.onNodeWithText("Only one-time codes and alerts about your account or money will still reach you", substring = true).assertExists()
        captureScreenRoboImage("build/outputs/roborazzi/block-business-dialog.png")
    }

    @Test fun blockingAPersonReadsAsBefore() {
        chat("+919811111111")
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Block").performClick()
        compose.onNodeWithText("You won't get their messages or calls", substring = true).assertExists()
    }

    @Test fun blockingAGovernmentSenderSaysItsNoticesStillArrive() {
        chat("AX-SOMEGV-G")
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Block").performClick()
        compose.onNodeWithText("Only government notices, one-time codes", substring = true).assertExists()
    }

    @Test fun settingsHidesTheRowWithNothingBlockedAndSumsUpALongList() {
        val blocked = androidx.compose.runtime.mutableStateListOf<String>()
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) {
                SettingsScreen(Prefs.inMemory(), true, emptyList(), "0", blockedBusinesses = blocked.toList(), onUnblockBusiness = { blocked -= it })
            }
        }
        compose.onNodeWithText("Blocked businesses").assertDoesNotExist()
        blocked += listOf("AAAAAA", "BBBBBB", "CCCCCC")
        compose.waitForIdle()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Blocked businesses"))
        compose.onNodeWithText("and 1 more", substring = true).assertExists()
        compose.onNodeWithText("Blocked businesses").performClick()
        compose.onAllNodesWithText("Unblock")[1].performClick()
        compose.waitForIdle()
        assertEquals(listOf("AAAAAA", "CCCCCC"), blocked.toList())
        compose.onNodeWithText("Only one-time codes", substring = true).assertExists() // still open for the rest
    }

    @Test fun aBlockedBusinessChatOffersUnblock() {
        var unblocked = false
        chat("VM-HDFCBK", blocked = true) { unblocked = true }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Block").assertDoesNotExist()
        compose.onNodeWithText("Unblock").performClick()
        assertTrue(unblocked)
    }

    @Test fun settingsListsBlockedBusinessesAndUnblocksOne() {
        var unblocked: String? = null
        compose.setContent {
            SandeshTheme(Prefs.inMemory().apply { updateDynamicColor(false) }) {
                SettingsScreen(Prefs.inMemory(), true, emptyList(), "0", blockedBusinesses = listOf("HDFCBK"), onUnblockBusiness = { unblocked = it })
            }
        }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Blocked businesses"))
        compose.onNodeWithText("Blocked businesses").performClick()
        compose.onNodeWithText("Only one-time codes", substring = true).assertExists()
        captureScreenRoboImage("build/outputs/roborazzi/blocked-businesses.png")
        compose.onNodeWithText("Unblock").performClick()
        assertEquals("HDFCBK", unblocked)
    }
}

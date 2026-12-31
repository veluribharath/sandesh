package app.sandesh.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.sandesh.core.Category
import app.sandesh.data.Contacts
import app.sandesh.data.Pinned
import app.sandesh.settings.Prefs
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

/** Pin chats, come back to where you were, the press-and-hold tip and Mark all read. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class InboxImprovementsTest {
    // The compose rule starts its activity before @Before runs, so register it in an earlier rule.
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            Contacts.preload(SampleData.names)
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    private val chats = SampleData.conversations

    @Test fun pinnedChatsComeFirstAndStayNewestFirst() {
        val personal = chats.filter { it.category == Category.PERSONAL }
        val sorted = pinnedFirst(personal, setOf(6L, 4L))
        assertEquals(listOf(4L, 6L, 1L, 2L, 3L, 5L), sorted.map { it.threadId })
        assertEquals(personal, pinnedFirst(personal, null))
    }

    @Test fun pinTogglesAndForgetsDeletedChats() {
        val pins = Pinned.inMemory()
        pins.toggle(listOf(1L, 2L))
        assertEquals(setOf(1L, 2L), pins.ids)
        pins.toggle(listOf(2L, 3L)) // not all pinned yet: pins both
        assertEquals(setOf(1L, 2L, 3L), pins.ids)
        pins.toggle(listOf(2L, 3L)) // all pinned: unpins both
        assertEquals(setOf(1L), pins.ids)
        pins.retain(setOf(5L))
        assertTrue(pins.ids.isEmpty())
    }

    @Test fun pinFromSelectionBar() {
        var pinnedNow: Set<Long>? = null
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) {
                ConversationListScreen(chats, null, {}, {}, {}, initialSelection = setOf(5L), pinned = emptySet(), onTogglePin = { pinnedNow = it })
            }
        }
        compose.onNodeWithContentDescription("Pin to top").performClick()
        assertEquals(setOf(5L), pinnedNow)
    }

    @Test fun comingBackRestoresTabAndSearch() {
        val place = InboxPlace()
        var shown by mutableStateOf(true)
        var lastSearch: String? = null
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) {
                if (shown) ConversationListScreen(chats, emptySet(), { lastSearch = it }, {}, {}, place = place)
            }
        }
        compose.onNodeWithContentDescription("${Category.TRANSACTIONS.label}, 1 unread").performClick()
        compose.waitForIdle()
        shown = false // opened a chat
        compose.waitForIdle()
        assertEquals(Category.TRANSACTIONS, place.tab)
        shown = true // pressed Back
        compose.waitForIdle()
        compose.onNodeWithText("Dear Customer", substring = true).assertIsDisplayed()

        place.query = "Hyderabad"
        shown = false; compose.waitForIdle()
        place.query = "Hyderabad" // as if left while searching
        shown = true; compose.waitForIdle()
        assertEquals("Hyderabad", lastSearch)
        assertEquals(0 to 0, place.searchScroll)
        // Coming back to the search doesn't pop the keyboard over the results.
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).assertIsNotFocused()
        compose.onNodeWithText("Hyderabad").assertIsDisplayed()
    }

    @Test fun searchingAContactsNumberFindsThemWithOrWithoutTheCountryCode() {
        val chat = chats.first { it.category == Category.PERSONAL }
            .copy(address = "+919811111111", name = "Amma")
        var query by mutableStateOf("9811111111")
        var newSearch by mutableStateOf(false)
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) {
                androidx.compose.runtime.key(query, newSearch) {
                    ConversationListScreen(listOf(chat), emptySet(), {}, {}, {}, initialQuery = query, newSearch = newSearch)
                }
            }
        }
        for (new in listOf(false, true)) for (q in listOf("9811111111", "98111 11111", "+91 98111-11111", "09811111111", "919811111111", "98111")) {
            query = q; newSearch = new
            compose.waitForIdle()
            compose.onNodeWithText("Amma").assertIsDisplayed()
        }
        for (new in listOf(false, true)) for (q in listOf("45000", "81111")) {
            query = q; newSearch = new
            compose.waitForIdle()
            compose.onNodeWithText("Amma").assertDoesNotExist()
        }
    }

    @Test fun startingASearchOpensTheKeyboard() {
        compose.setContent { SandeshTheme(Prefs.inMemory()) { ConversationListScreen(chats, null, {}, {}, {}) } }
        compose.onNodeWithText("Search messages").performClick()
        compose.waitForIdle()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).assertIsFocused()
    }

    @Test fun withoutPlaceItStartsOnPersonal() {
        var shown by mutableStateOf(true)
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) { if (shown) ConversationListScreen(chats, null, {}, {}, {}) }
        }
        compose.onNodeWithContentDescription("${Category.TRANSACTIONS.label}, 1 unread").performClick()
        shown = false; compose.waitForIdle()
        shown = true; compose.waitForIdle()
        compose.onNodeWithText("Reached Hyderabad", substring = true).assertIsDisplayed()
    }

    @Test fun fixedTabsShowAllFourAndSpamInTheSearchBar() {
        val spam = chats.first().copy(threadId = 99, spamReason = "x")
        var openedSpam = false
        var tab: String? = null
        compose.setContent {
            SandeshTheme(Prefs.inMemory().apply { updateTextSize(app.sandesh.settings.TextSize.EXTRA_LARGE) }) {
                ConversationListScreen(chats + spam, null, {}, {}, {}, onOpenSpam = { openedSpam = true }, tabStyle = TabStyle.FIXED)
            }
        }
        listOf("Personal, 2 unread", "${Category.TRANSACTIONS.label}, 1 unread", "OTPs, 1 unread", "Deals, 1 unread").forEach {
            compose.onNodeWithContentDescription(it).assertIsDisplayed()
        }
        compose.onNodeWithText(Category.TRANSACTIONS.label).assertIsDisplayed()
        compose.onNodeWithText("Deals").assertIsDisplayed()
        compose.onNodeWithContentDescription("Deals, 1 unread").performClick()
        compose.onNodeWithText("Flat 60% off", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Spam, 1 chats").performClick()
        assertTrue(openedSpam)
    }

    @Test fun pressAndHoldClosesTheTip() {
        var tip by mutableStateOf(true)
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) {
                ConversationListScreen(chats, null, {}, {}, {}, longPressTip = tip, onDismissTip = { tip = false })
            }
        }
        compose.onNodeWithText("Tip: press and hold", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Reached Hyderabad", substring = true).performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(false, tip)
    }

    @Test fun markAllReadMarksOnlyThisTabsUnreadChats() {
        var marked: Set<Long>? = null
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) {
                ConversationListScreen(chats, null, {}, {}, {}, onMarkRead = { marked = it }, markAllRead = true)
            }
        }
        compose.onNodeWithText("2 unread chats").assertIsDisplayed()
        compose.onAllNodesWithText("Mark all read")[0].performClick() // [1] is the next tab, composed off screen
        assertEquals(setOf(1L, 3L), marked)
    }
}

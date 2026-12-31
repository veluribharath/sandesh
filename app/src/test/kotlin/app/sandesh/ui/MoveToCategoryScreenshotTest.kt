package app.sandesh.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import app.sandesh.Screen
import app.sandesh.core.Category
import app.sandesh.data.Contacts
import app.sandesh.data.Conversation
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

/** "Move to category": a bank alert the rules put in Deals, moved where it belongs. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class MoveToCategoryScreenshotTest {
    private val now = System.currentTimeMillis()

    // A bank message full of offer words lands in Deals by the rules.
    private val misfiled = Conversation(
        40, "VM-MANGOB", "Your credit card statement is ready. Get 5% cashback offer on bill payment, pay now.",
        now - 20 * 60_000L, 1, Category.PROMOTIONS,
    )
    private val inbox = SampleData.conversations + misfiled

    @Before fun setUp() {
        Contacts.preload(SampleData.names)
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    /** Dialogs open in their own window, so these capture the whole screen. */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun screenShot(name: String, content: @Composable () -> Unit) {
        val prefs = Prefs.inMemory().apply { updateDynamicColor(false) }
        listOf("light" to "+notnight", "dark" to "+night").forEach { (mode, q) ->
            RuntimeEnvironment.setQualifiers(q)
            androidx.test.core.app.ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { a -> a.setContent { SandeshTheme(prefs) { content() } } }
                shadowOf(android.os.Looper.getMainLooper()).idle()
                com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name-$mode.png")
            }
        }
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        val prefs = Prefs.inMemory().apply { updateDynamicColor(false) }
        listOf("light" to "+notnight", "dark" to "+night").forEach { (mode, q) ->
            RuntimeEnvironment.setQualifiers(q)
            captureRoboImage("build/outputs/roborazzi/$name-$mode.png") { SandeshTheme(prefs) { content() } }
        }
    }

    private val nav: @Composable () -> Unit = { HomeNavigationBar(Screen.Inbox) {} }

    @Test fun selected() = shot("move-selected") {
        ConversationListScreen(inbox, null, {}, {}, {}, nav, initialTab = Category.PROMOTIONS, initialSelection = setOf(40L), onMoveToSpam = {})
    }

    @Test fun deleteToRecentlyDeleted() = screenShot("delete-to-bin") {
        ConversationListScreen(inbox, null, {}, {}, {}, nav, initialSelection = setOf(SampleData.conversations.first().threadId), initialConfirmDelete = true, deleteToBin = true)
    }

    @Test fun picker() = screenShot("move-picker") {
        ConversationListScreen(
            inbox, null, {}, {}, {}, nav,
            initialTab = Category.PROMOTIONS, initialSelection = setOf(40L), initialPicker = true, onMoveToSpam = {},
        )
    }

    /** Once moved, the chat lives in Updates and the picker offers "Automatic". */
    @Test fun pickerAfterMove() = screenShot("move-picker-moved") {
        val moved = misfiled.copy(category = Category.TRANSACTIONS, overridden = true)
        ConversationListScreen(
            SampleData.conversations + moved, null, {}, {}, {}, nav,
            initialTab = Category.TRANSACTIONS, initialSelection = setOf(40L), initialPicker = true,
        )
    }
}

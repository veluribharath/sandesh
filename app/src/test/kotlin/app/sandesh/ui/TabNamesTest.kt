package app.sandesh.ui

import android.app.NotificationManager
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.sandesh.core.Category
import app.sandesh.data.Contacts
import app.sandesh.notify.Notifications
import app.sandesh.settings.Prefs
import app.sandesh.settings.TextSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Tab names fit the tab row, and reach the places outside the app that show them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // measure real glyph widths
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
class TabNamesTest {
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            Contacts.preload(SampleData.names)
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    /** Each name is whole, also in bold when its tab is chosen, on a narrow phone. */
    private fun check(phoneFont: Float) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, phoneFont)) {
                SandeshTheme(Prefs.inMemory().apply { updateTextSize(TextSize.EXTRA_LARGE) }) {
                    ConversationListScreen(emptyList(), null, {}, {}, {}, tabStyle = TabStyle.FIXED, initialTab = Category.TRANSACTIONS)
                }
            }
        }
        Category.entries.forEach { c ->
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(c.label, useUnmergedTree = true).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            val l = layouts.single()
            assertFalse("${c.label} is cut off at $phoneFont", l.isLineEllipsized(0))
        }
    }

    @Test fun namesFitAtExtraLarge() = check(1f)
    @Test fun namesFitAtExtraLargeOnALargePhoneFont() = check(1.3f)
    @Test fun namesFitAtTheLargestPhoneFont() = check(2f)

    /** Android's own notification settings show the same name, under the id older versions used. */
    @Test fun renamingATabRenamesItsNotificationChannel() {
        val context = RuntimeEnvironment.getApplication()
        Notifications.createChannels(context)
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel("transactions")
        assertEquals(Category.TRANSACTIONS.label, channel.name.toString())
    }
}

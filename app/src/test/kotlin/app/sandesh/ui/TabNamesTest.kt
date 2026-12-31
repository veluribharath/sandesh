package app.sandesh.ui

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sandesh.core.Category
import app.sandesh.data.Contacts
import app.sandesh.notify.Notifications
import app.sandesh.settings.Prefs
import app.sandesh.settings.TextSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        var chosen by mutableStateOf(Category.PERSONAL)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, phoneFont)) {
                SandeshTheme(Prefs.inMemory().apply { updateTextSize(TextSize.EXTRA_LARGE) }) {
                    key(chosen) { ConversationListScreen(emptyList(), null, {}, {}, {}, tabStyle = TabStyle.FIXED, initialTab = chosen) }
                }
            }
        }
        for (tab in Category.entries) {
            chosen = tab
            compose.waitForIdle()
            val layouts = Category.entries.map { c ->
                val found = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(c.label, useUnmergedTree = true).fetchSemanticsNode()
                    .config[SemanticsActions.GetTextLayoutResult].action!!(found)
                val l = found.single()
                assertFalse("${c.label} is cut off at $phoneFont with ${tab.label} chosen", l.isLineEllipsized(0))
                // 80 of the tab's 86dp, plus a little for rounding: neighbouring names must not touch.
                val width = with(l.layoutInput.density) { l.multiParagraph.maxIntrinsicWidth.toDp() }
                assertTrue("${c.label} is $width wide at $phoneFont with ${tab.label} chosen", width <= 82.dp)
                l
            }
            assertEquals("all four names are the same size", 1, layouts.map { it.layoutInput.style.fontSize }.distinct().size)
            layouts.forEach {
                val ratio = with(it.layoutInput.density) { it.layoutInput.style.run { lineHeight.toPx() / fontSize.toPx() } }
                assertTrue("line is $ratio times the letters at $phoneFont", ratio < 1.5f)
            }
        }
    }

    @Test fun namesFitAtExtraLarge() = check(1f)
    @Test fun namesFitAtExtraLargeOnALargePhoneFont() = check(1.3f)
    @Test fun namesFitWhereAndroidEnlargesSmallTextMost() = check(1.5f)
    @Test fun namesFitAtTheLargestPhoneFont() = check(2f)

    @Test fun aWindowWithNoRoomDoesNotCrash() {
        var width by mutableStateOf(0.dp)
        compose.setContent {
            SandeshTheme(Prefs.inMemory()) {
                Box(Modifier.width(width)) { ConversationListScreen(emptyList(), null, {}, {}, {}, tabStyle = TabStyle.FIXED) }
            }
        }
        for (w in listOf(0, 10, 24, 40, 360)) { width = w.dp; compose.waitForIdle() }
    }

    /** Android's own notification settings show the same name, under the id older versions used. */
    @Test fun renamingATabRenamesItsNotificationChannel() {
        val context = RuntimeEnvironment.getApplication()
        val nm = context.getSystemService(NotificationManager::class.java)
        // As an older version left it.
        nm.createNotificationChannel(NotificationChannel("transactions", "Bank & UPI alerts", NotificationManager.IMPORTANCE_HIGH))
        Notifications.createChannels(context)
        val channel = nm.getNotificationChannel("transactions")
        assertEquals(Category.TRANSACTIONS.label, channel.name.toString())
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertEquals(Category.PROMOTIONS.label, nm.getNotificationChannel(Notifications.channelId(Category.PROMOTIONS)).name.toString())
    }
}

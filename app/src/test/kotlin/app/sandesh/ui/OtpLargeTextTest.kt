package app.sandesh.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Every digit of a code is visible, however large the text and narrow the phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
class OtpLargeTextTest {
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    private fun check(code: String, shown: String, fontScale: Float) {
        compose.setContent {
            SandeshTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    // What an inbox row on a 360dp phone leaves for the code and its Copy button.
                    Box(Modifier.width(240.dp)) { OtpWithCopy(code) }
                }
            }
        }
        val node = compose.onNodeWithText(shown).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        val layout = layouts.single()
        val box = node.fetchSemanticsNode().size
        shown.indices.filterNot { shown[it] == ' ' }.forEach { i ->
            val digit = layout.getBoundingBox(i)
            assertTrue("$code at $fontScale: digit $i ends at ${digit.right} of ${box.width}", digit.right <= box.width + 1)
            assertTrue("$code at $fontScale: digit $i ends at ${digit.bottom} of ${box.height}", digit.bottom <= box.height + 1)
        }
        compose.onNodeWithText("Copy", substring = true).assertIsDisplayed()
    }

    @Test fun eightDigitsAtExtraLarge() = check("58392017", "583 920 17", 1.3f)
    @Test fun sixDigitsAtExtraLargeOnALargePhoneFont() = check("739201", "739 201", 1.7f)
    @Test fun eightDigitsAtTheLargestPhoneFont() = check("58392017", "583 920 17", 2.6f)
}

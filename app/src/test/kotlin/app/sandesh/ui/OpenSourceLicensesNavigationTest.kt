package app.sandesh.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.sandesh.settings.Prefs
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Settings opens the licenses screen, which shows the license and goes back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class OpenSourceLicensesNavigationTest {
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun settingsRowOpensTheLicenses() {
        var opened = 0
        compose.setContent {
            SettingsScreen(Prefs.inMemory(), true, emptyList(), "0.12.3", onOpenLicenses = { opened++ })
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Open-source licenses"))
        compose.onNodeWithText("Open-source licenses").performClick()
        assertEquals(1, opened)
    }

    @Test fun licensesScreenShowsTheLicenseAndGoesBack() {
        var back = 0
        compose.setContent { OpenSourceLicensesScreen(onBack = { back++ }) }
        compose.onNodeWithText("Jetpack Compose").assertExists()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Apache License 2.0"))
        compose.onNodeWithText("Apache License 2.0").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, back)
    }
}

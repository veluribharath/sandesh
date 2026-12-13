package app.sandesh.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import app.sandesh.settings.NotifyMode
import app.sandesh.settings.OtpCleanup
import app.sandesh.settings.Prefs
import app.sandesh.core.Category
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Whole-page renders of long screens, so nothing below the fold goes unseen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h2600dp-xhdpi")
class TallScreenshotTest {
    @Before fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @Test fun settingsFull() {
        val prefs = Prefs.inMemory().apply {
            updateDynamicColor(false)
            updateNotifyMode(Category.PROMOTIONS, NotifyMode.SILENT)
            updateOtpCleanup(OtpCleanup.DAY)
        }
        captureRoboImage("build/outputs/roborazzi/settings-full.png") {
            SandeshTheme(prefs) { SettingsScreen(prefs, true, listOf(Sim(1, "SIM 1 · Personal"), Sim(2, "SIM 2 · Work")), "0.3.0") }
        }
    }

    @Test fun financeFull() = captureRoboImage("build/outputs/roborazzi/finance-full.png") {
        SandeshTheme(Prefs.inMemory().apply { updateDynamicColor(false) }) {
            FinanceContent("December 2026", false, SampleData.finance, {}, {}, { _, _ -> })
        }
    }
}

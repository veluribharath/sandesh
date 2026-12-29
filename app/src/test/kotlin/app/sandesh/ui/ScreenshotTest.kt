package app.sandesh.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import org.robolectric.Shadows.shadowOf
import app.sandesh.Screen
import app.sandesh.core.Category
import app.sandesh.data.Contacts
import app.sandesh.settings.Prefs
import app.sandesh.settings.TextSize
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders each screen with sample data, in light and dark, to app/build/outputs/roborazzi/.
 * Run: ./gradlew :app:testIndiaDebugUnitTest --tests '*ScreenshotTest*' -Proborazzi.test.record=true
 * Uses Sandesh's own palette; on a phone with Android 12+ the wallpaper colours replace it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class ScreenshotTest {

    @Before fun setUp() {
        Contacts.preload(SampleData.names)
        // Roborazzi hosts each screen in a ComponentActivity; register it here rather than
        // shipping ui-test-manifest's exported activity inside the real app.
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    private fun shot(name: String, prefs: Prefs = Prefs.inMemory().apply { updateDynamicColor(false) }, content: @Composable () -> Unit) {
        listOf("light" to "+notnight", "dark" to "+night").forEach { (mode, q) ->
            RuntimeEnvironment.setQualifiers(q)
            captureRoboImage("build/outputs/roborazzi/$name-$mode.png") { SandeshTheme(prefs) { content() } }
        }
    }

    private val nav: @Composable () -> Unit = { HomeNavigationBar(Screen.Inbox) {} }

    @Test fun inbox() = shot("inbox") {
        ConversationListScreen(SampleData.conversations, null, {}, {}, {}, nav)
    }

    @Test fun inboxBank() = shot("inbox-bank") {
        ConversationListScreen(SampleData.conversations, null, {}, {}, {}, nav, initialTab = Category.TRANSACTIONS)
    }

    @Test fun inboxOtp() = shot("inbox-otp") {
        ConversationListScreen(SampleData.conversations, null, {}, {}, {}, nav, initialTab = Category.OTP)
    }

    @Test fun inboxEmpty() = shot("inbox-empty") {
        ConversationListScreen(emptyList(), null, {}, {}, {}, nav)
    }

    @Test fun inboxLargeText() = shot("inbox-large-text", Prefs.inMemory().apply { updateDynamicColor(false); updateTextSize(TextSize.EXTRA_LARGE) }) {
        ConversationListScreen(SampleData.conversations, null, {}, {}, {}, nav)
    }

    @Test fun inboxSelecting() = shot("inbox-selecting") {
        ConversationListScreen(SampleData.conversations, null, {}, {}, {}, nav, initialSelection = setOf(2L, 5L))
    }

    @Test fun conversationSelecting() = shot("conversation-selecting") {
        ConversationScreen("+919876543210", SampleData.messages, "", {}, { _, _, _ -> }, {}, {}, initialSelection = setOf("s4", "s5"))
    }

    @Test fun settings() = shot("settings") {
        SettingsScreen(Prefs.inMemory(), true, listOf(Sim(1, "SIM 1 · Personal"), Sim(2, "SIM 2 · Work")), "0.2.0") {
            HomeNavigationBar(Screen.Settings) {}
        }
    }

    @Test fun conversation() = shot("conversation") {
        ConversationScreen("+919876543210", SampleData.messages, "", {}, { _, _, _ -> }, {}, {})
    }

    @Test fun conversationBank() = shot("conversation-bank") {
        ConversationScreen("AD-MANGOB-S", SampleData.bankMessages, "", {}, { _, _, _ -> }, {}, {})
    }

    @Test fun newMessage() = shot("new-message") {
        NewMessageScreen("", {}, { _, _, _, _ -> })
    }

    @Test fun setup() = shot("setup") { SetupScreen {} }

    @Test fun finance() = shot("finance") {
        FinanceContent("December 2026", false, SampleData.finance, {}, {}, { _, _ -> }, bottomBar = { HomeNavigationBar(Screen.Finance) {} })
    }

    @Test fun financeEmpty() = shot("finance-empty") {
        FinanceContent("November 2026", true, emptyList(), {}, {}, { _, _ -> }, bottomBar = { HomeNavigationBar(Screen.Finance) {} })
    }

    @Test fun financeAccounts() = shot("finance-accounts") {
        FinanceContent("December 2026", false, SampleData.finance, {}, {}, { _, _ -> },
            accounts = SampleData.accounts, initialView = FinanceView.ACCOUNTS, bottomBar = { HomeNavigationBar(Screen.Finance) {} })
    }

    @Test fun financeAccountsShown() = shot("finance-accounts-shown") {
        FinanceContent("December 2026", false, SampleData.finance, {}, {}, { _, _ -> }, showBalances = true,
            accounts = SampleData.accounts, initialView = FinanceView.ACCOUNTS, bottomBar = { HomeNavigationBar(Screen.Finance) {} })
    }

    @Test fun financeAccountDetail() = shot("finance-account-detail") {
        FinanceContent("December 2026", false, SampleData.finance, {}, {}, { _, _ -> }, showBalances = true,
            accounts = SampleData.accounts, accountMessages = { SampleData.mangoMessages }, initialView = FinanceView.ACCOUNTS,
            initialAccount = SampleData.accounts.first().key, bottomBar = { HomeNavigationBar(Screen.Finance) {} })
    }

    @Test fun financeAccountMessageOpen() = shot("finance-account-message") {
        AccountDetail(SampleData.accounts.first(), SampleData.mangoMessages, false, {}, {}, { _, _ -> }, initiallyExpanded = 101)
    }

    @Test fun licenses() = shot("licenses") { OpenSourceLicensesScreen(onBack = {}) }
}

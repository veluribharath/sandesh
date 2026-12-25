package app.sandesh.settings

import app.sandesh.Edition
import app.sandesh.byRegion
import app.sandesh.core.Region
import android.content.Context
import android.content.SharedPreferences
import app.sandesh.core.Category
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ThemeMode(val label: String) { SYSTEM("Follow phone"), LIGHT("Light"), DARK("Dark") }

/** How much bigger than the phone's own text size Sandesh draws its text. */
enum class TextSize(val label: String, val scale: Float) {
    NORMAL("Normal", 1f),
    LARGE("Large", 1.15f),
    EXTRA_LARGE("Extra large", 1.3f),
}

/** How a category's new messages announce themselves. */
enum class NotifyMode(val label: String) { POPUP("Alert"), SILENT("Silent"), OFF("Off") }

/** Delete OTP messages once they're this old; codes expire in minutes anyway. */
enum class OtpCleanup(val label: String, val days: Int) { NEVER("Never", 0), DAY("After 1 day", 1), WEEK("After 7 days", 7) }

/**
 * New features that start switched off, so they can reach main safely and be turned on per
 * phone from Settings > Try new features once they've been tried on a real phone.
 */
enum class Feature(val title: String, val detail: String, val defaultOn: Boolean = false) {
    BILL_REMINDERS("Card bill reminders", "A reminder a few days before a credit card bill is due"),
    UPCOMING("Upcoming tab", "Card bills, train and flight tickets, and parcels, read from SMS"),
    // Fake toll and package texts are so common in the US that its edition starts with this on.
    SPAM("Spam folder", "Likely scam texts arrive silently in a Spam folder. Nothing is deleted.", defaultOn = Region.isUs),
    STARS("Starred messages and new search", "Star messages to keep them handy; search shows every matching message"),
    RECENTLY_DELETED("Recently deleted", "Deleted chats wait 30 days in Recently deleted, so you can put them back"),
    PINS("Pin chats", "Keep chosen chats at the top of their tab"),
    KEEP_PLACE("Come back to where you were", "Back from a chat returns to the same tab, search and scroll position", defaultOn = true),
    TIPS("Tips and Mark all read", "A one-time tip about press and hold, and a Mark all read button on each tab"),
    HAPTICS("Vibration feedback", "A short buzz when you copy ${byRegion("an OTP", "a code")}, pin, move, delete or mark chats read"),
    FIXED_TABS("Four fixed inbox tabs", "Personal, Bank, ${Category.OTP.label} and Deals always fit on screen, even with large text. Spam moves to the search bar.", defaultOn = true);

    /** False for features this edition doesn't have: they stay off and Settings doesn't list them. */
    val available: Boolean get() = Edition.hasFinance || (this != BILL_REMINDERS && this != UPCOMING)
}

/** How many days before a card's pay-by date to remind; another reminder comes on the day. */
enum class BillReminder(val label: String, val days: Int) { OFF("Off", 0), ONE("1 day", 1), THREE("3 days", 3), FIVE("5 days", 5) }

/**
 * The user's choices, kept on this phone only. Each value is Compose state, so
 * screens redraw as soon as a setting changes.
 */
class Prefs private constructor(private val sp: SharedPreferences?) {
    var themeMode by mutableStateOf(enumOf(sp?.getString(THEME, null), ThemeMode.SYSTEM))
        private set
    var textSize by mutableStateOf(enumOf(sp?.getString(TEXT_SIZE, null), TextSize.NORMAL))
        private set
    var dynamicColor by mutableStateOf(sp?.getBoolean(DYNAMIC, true) ?: true)
        private set
    var otpCopyInNotification by mutableStateOf(sp?.getBoolean(OTP_COPY, true) ?: true)
        private set
    /** Ask for fingerprint, face or PIN before Finance shows balances. */
    var balanceLock by mutableStateOf(sp?.getBoolean(BALANCE_LOCK, true) ?: true)
        private set
    /** Subscription id of the SIM to send from by default, or -1 for "ask / first SIM". */
    var defaultSim by mutableStateOf(sp?.getInt(SIM, -1) ?: -1)
        private set

    var hideOnLockScreen by mutableStateOf(sp?.getBoolean(LOCK, false) ?: false)
        private set
    var otpCleanup by mutableStateOf(enumOf(sp?.getString(OTP_CLEANUP, null), OtpCleanup.NEVER))
        private set
    /** Move likely scam texts to the Spam folder, silently. */
    var hideSpam by mutableStateOf(sp?.getBoolean(HIDE_SPAM, true) ?: true)
        private set
    var billReminder by mutableStateOf(enumOf(sp?.getString(BILL_REMINDER, null), BillReminder.THREE))
        private set
    /** The one-time "press and hold a chat" tip was closed (or the user found long-press on their own). */
    var longPressTipSeen by mutableStateOf(sp?.getBoolean(TIP_LONG_PRESS, false) ?: false)
        private set
    fun markLongPressTipSeen() { if (!longPressTipSeen) { longPressTipSeen = true; sp?.edit()?.putBoolean(TIP_LONG_PRESS, true)?.apply() } }

    private val features = Feature.entries.associateWith { f -> mutableStateOf(sp?.getBoolean(FEATURE + f.name, f.defaultOn) ?: f.defaultOn) }

    fun isOn(f: Feature): Boolean = f.available && features.getValue(f).value
    fun setFeature(f: Feature, on: Boolean) { features.getValue(f).value = on; sp?.edit()?.putBoolean(FEATURE + f.name, on)?.apply() }

    private val notifyModes = Category.entries.associateWith { c ->
        // Deals arrive quietly unless the user asks otherwise.
        val default = if (c == Category.PROMOTIONS) NotifyMode.SILENT else NotifyMode.POPUP
        mutableStateOf(enumOf(sp?.getString(NOTIFY + c.name, null), default))
    }

    fun notifyMode(c: Category): NotifyMode = notifyModes.getValue(c).value
    fun updateNotifyMode(c: Category, v: NotifyMode) { notifyModes.getValue(c).value = v; sp?.edit()?.putString(NOTIFY + c.name, v.name)?.apply() }
    fun updateHideOnLockScreen(v: Boolean) { hideOnLockScreen = v; sp?.edit()?.putBoolean(LOCK, v)?.apply() }
    fun updateOtpCleanup(v: OtpCleanup) { otpCleanup = v; sp?.edit()?.putString(OTP_CLEANUP, v.name)?.apply() }

    fun updateHideSpam(v: Boolean) { hideSpam = v; sp?.edit()?.putBoolean(HIDE_SPAM, v)?.apply() }
    fun updateBillReminder(v: BillReminder) { billReminder = v; sp?.edit()?.putString(BILL_REMINDER, v.name)?.apply() }
    fun updateThemeMode(v: ThemeMode) { themeMode = v; sp?.edit()?.putString(THEME, v.name)?.apply() }
    fun updateTextSize(v: TextSize) { textSize = v; sp?.edit()?.putString(TEXT_SIZE, v.name)?.apply() }
    fun updateDynamicColor(v: Boolean) { dynamicColor = v; sp?.edit()?.putBoolean(DYNAMIC, v)?.apply() }
    fun updateOtpCopyInNotification(v: Boolean) { otpCopyInNotification = v; sp?.edit()?.putBoolean(OTP_COPY, v)?.apply() }
    fun updateBalanceLock(v: Boolean) { balanceLock = v; sp?.edit()?.putBoolean(BALANCE_LOCK, v)?.apply() }
    fun updateDefaultSim(v: Int) { defaultSim = v; sp?.edit()?.putInt(SIM, v)?.apply() }

    companion object {
        private const val THEME = "theme"
        private const val TEXT_SIZE = "text_size"
        private const val DYNAMIC = "dynamic_color"
        private const val OTP_COPY = "otp_copy_in_notification"
        private const val BALANCE_LOCK = "balance_lock"
        private const val SIM = "default_sim"
        private const val LOCK = "hide_on_lock_screen"
        private const val OTP_CLEANUP = "otp_cleanup"
        private const val NOTIFY = "notify_"
        private const val BILL_REMINDER = "bill_reminder"
        private const val HIDE_SPAM = "hide_spam"
        private const val FEATURE = "feature_"
        private const val TIP_LONG_PRESS = "tip_long_press_seen"

        @Volatile private var instance: Prefs? = null

        internal fun resetForTests() { instance = null }

        fun get(context: Context): Prefs = instance ?: synchronized(this) {
            instance ?: Prefs(context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)).also { instance = it }
        }

        /** Defaults only, nothing saved: for previews and screenshot tests. */
        fun inMemory() = Prefs(null)

        /** In-memory, with every new feature on: for screenshot tests of those features. */
        fun allFeatures() = Prefs(null).apply { Feature.entries.forEach { setFeature(it, true) } }

        private inline fun <reified E : Enum<E>> enumOf(name: String?, default: E): E =
            enumValues<E>().firstOrNull { it.name == name } ?: default
    }
}

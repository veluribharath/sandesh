package app.sandesh.settings

import android.content.Context
import android.content.SharedPreferences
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
    var showBalances by mutableStateOf(sp?.getBoolean(BALANCES, false) ?: false)
        private set
    /** Subscription id of the SIM to send from by default, or -1 for "ask / first SIM". */
    var defaultSim by mutableStateOf(sp?.getInt(SIM, -1) ?: -1)
        private set

    fun updateThemeMode(v: ThemeMode) { themeMode = v; sp?.edit()?.putString(THEME, v.name)?.apply() }
    fun updateTextSize(v: TextSize) { textSize = v; sp?.edit()?.putString(TEXT_SIZE, v.name)?.apply() }
    fun updateDynamicColor(v: Boolean) { dynamicColor = v; sp?.edit()?.putBoolean(DYNAMIC, v)?.apply() }
    fun updateOtpCopyInNotification(v: Boolean) { otpCopyInNotification = v; sp?.edit()?.putBoolean(OTP_COPY, v)?.apply() }
    fun updateShowBalances(v: Boolean) { showBalances = v; sp?.edit()?.putBoolean(BALANCES, v)?.apply() }
    fun updateDefaultSim(v: Int) { defaultSim = v; sp?.edit()?.putInt(SIM, v)?.apply() }

    companion object {
        private const val THEME = "theme"
        private const val TEXT_SIZE = "text_size"
        private const val DYNAMIC = "dynamic_color"
        private const val OTP_COPY = "otp_copy_in_notification"
        private const val BALANCES = "show_balances"
        private const val SIM = "default_sim"

        @Volatile private var instance: Prefs? = null

        fun get(context: Context): Prefs = instance ?: synchronized(this) {
            instance ?: Prefs(context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)).also { instance = it }
        }

        /** Defaults only, nothing saved: for previews and screenshot tests. */
        fun inMemory() = Prefs(null)

        private inline fun <reified E : Enum<E>> enumOf(name: String?, default: E): E =
            enumValues<E>().firstOrNull { it.name == name } ?: default
    }
}

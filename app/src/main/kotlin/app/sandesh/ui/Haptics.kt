package app.sandesh.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import app.sandesh.settings.Feature
import app.sandesh.settings.Prefs

/**
 * A short buzz that confirms an action worked (copied, pinned, deleted). Uses the phone's own
 * touch feedback, so it follows the system "Touch feedback" setting and needs no permission.
 * Long-press already buzzes on its own (Compose does that), so it isn't repeated here.
 */
class Haptics(private val view: View, private val prefs: Prefs) {
    val on: Boolean get() = prefs.isOn(Feature.HAPTICS)

    fun confirm() {
        if (!on) return
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
    }
}

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    val context = LocalContext.current
    return remember(view) { Haptics(view, Prefs.get(context)) }
}

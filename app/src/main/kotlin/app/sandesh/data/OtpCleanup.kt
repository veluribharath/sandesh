package app.sandesh.data

import android.content.Context
import app.sandesh.settings.Prefs

/** Removes old OTP messages if the user turned that on in Settings. Runs on app start and on each new SMS. */
object OtpCleanupTask {
    fun run(context: Context) {
        val days = Prefs.get(context).otpCleanup.days
        if (days <= 0) return
        runCatching {
            MessageStore(context).deleteOtpsOlderThan(System.currentTimeMillis() - days * 86_400_000L)
        }
    }
}

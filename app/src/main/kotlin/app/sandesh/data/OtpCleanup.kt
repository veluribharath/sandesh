package app.sandesh.data

import android.content.Context
import app.sandesh.settings.Prefs

/**
 * Removes old OTP messages if the user turned that on in Settings. Asked on app start and on each
 * new SMS, but it reads every old message, so it really runs at most every few hours, or straight
 * away after the setting changes.
 */
object OtpCleanupTask {
    private const val EVERY_MS = 6 * 60 * 60_000L

    fun run(context: Context) {
        val days = Prefs.get(context).otpCleanup.days
        if (days <= 0) return
        val sp = context.getSharedPreferences("otp_cleanup", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = sp.getLong("last_run", 0L)
        if (sp.getInt("days", -1) == days && now - last in 0 until EVERY_MS) return
        runCatching {
            MessageStore(context).deleteOtpsOlderThan(now - days * 86_400_000L)
            sp.edit().putLong("last_run", now).putInt("days", days).apply()
        }
    }
}

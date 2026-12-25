package app.sandesh.otp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat

/** Runs when the "Copy" button on the OTP notification is tapped. */
class CopyOtpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = intent.getStringExtra(EXTRA_CODE) ?: return
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
        copySensitive(context, app.sandesh.byRegion("OTP", "Code"), code)
        // Android 13+ shows its own "copied" confirmation; older phones get a toast, without the code.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, app.sandesh.byRegion("OTP copied", "Code copied"), Toast.LENGTH_SHORT).show()
        NotificationManagerCompat.from(context).cancel(app.sandesh.notify.Notifications.TAG_MESSAGE, notificationId)
        NotificationManagerCompat.from(context).cancel(notificationId)
    }

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
    }
}

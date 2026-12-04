package app.sandesh.otp

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Shows "OTP 482913 from HDFCBK  [Copy]" in the notification bar. */
object OtpNotifier {
    private const val CHANNEL_ID = "otp"

    fun show(context: Context, code: String, sender: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) return

        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "One-time passwords", NotificationManager.IMPORTANCE_HIGH)
        )

        val notificationId = code.hashCode()
        val copy = PendingIntent.getBroadcast(
            context,
            notificationId,
            Intent(context, CopyOtpReceiver::class.java)
                .putExtra(CopyOtpReceiver.EXTRA_CODE, code)
                .putExtra(CopyOtpReceiver.EXTRA_NOTIFICATION_ID, notificationId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle("OTP $code")
            .setContentText("from $sender")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setTimeoutAfter(10 * 60 * 1000L) // OTPs expire; tidy up after 10 minutes
            .addAction(0, "Copy", copy)
            .build()

        NotificationManagerCompat.from(context).notify(notificationId, notification)
    }
}

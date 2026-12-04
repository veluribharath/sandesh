package app.sandesh.sms

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.TelephonyManager

/**
 * "Reply with a message" when declining a call ("Can't talk now, call you later").
 * The phone app asks the default SMS app to send it, without opening any screen.
 */
class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            val recipients = intent.data?.schemeSpecificPart?.split(',', ';').orEmpty()
            if (!text.isNullOrBlank()) {
                recipients.map { it.trim() }.filter { it.isNotEmpty() }
                    .forEach { SmsSender.send(this, it, text) }
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}

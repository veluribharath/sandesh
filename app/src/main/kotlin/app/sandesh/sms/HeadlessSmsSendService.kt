package app.sandesh.sms

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.TelephonyManager
import app.sandesh.core.SmsLink
import app.sandesh.settings.Prefs
import java.util.concurrent.Executors

/**
 * "Reply with a message" when declining a call ("Can't talk now, call you later").
 * The phone app asks the default SMS app to send it, without opening any screen.
 */
class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val link = SmsLink.parse(intent.data?.encodedSchemeSpecificPart)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: link.body
        val recipients = link.recipients
        val subId = subscriptionFrom(intent) ?: Prefs.get(this).defaultSim.takeIf { it >= 0 }
        if (text.isNullOrBlank() || recipients.isEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val app = applicationContext
        executor.execute {
            try {
                recipients.forEach { recipient ->
                    runCatching { SmsSender.send(app, recipient, text, subId) }
                }
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    companion object {
        private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "SandeshHeadlessSend").apply { isDaemon = true } }
    }
}

package app.sandesh.sms

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import app.sandesh.core.mms.MessageType
import app.sandesh.core.mms.PduParser
import app.sandesh.data.Blocking
import app.sandesh.notify.Notifications

/**
 * An MMS doesn't arrive whole. The carrier first sends a small "notification"
 * by WAP push saying where to download it; we verify the sender isn't blocked,
 * then ask Android's MMS service to fetch it over mobile data.
 */
class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val data = intent.getByteArrayExtra("data") ?: return
        val pdu = runCatching { PduParser.parse(data) }.getOrNull() ?: return
        if (pdu.headers.messageType != MessageType.NOTIFICATION_IND) return // e.g. delivery reports
        val location = pdu.headers.contentLocation ?: return
        val subId = subscriptionFrom(intent)
        val from = pdu.headers.from

        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try {
                // Blocked senders must not trigger automatic MMS downloads over mobile data.
                if (!from.isNullOrBlank() && Blocking.isBlocked(app, from)) return@Thread

                // Unique even when two pushes arrive in the same millisecond.
                val name = "dl-${java.util.UUID.randomUUID()}.pdu"
                MmsFiles.pruneOld(app)
                val file = MmsFiles.newFile(app, name)
                file.createNewFile()
                val done = PendingIntent.getBroadcast(
                    app, name.hashCode(),
                    Intent(MmsDownloadedReceiver.ACTION, null, app, MmsDownloadedReceiver::class.java)
                        .putExtra(MmsDownloadedReceiver.EXTRA_FILE, name)
                        .putExtra(MmsDownloadedReceiver.EXTRA_SUB_ID, subId ?: -1)
                        .putExtra(MmsDownloadedReceiver.EXTRA_FROM, from),
                    PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
                )
                try {
                    Radio.smsManager(app, subId)
                        .downloadMultimediaMessage(app, location, MmsFiles.uriFor(app, file), null, done)
                } catch (e: Exception) {
                    file.delete()
                    Notifications.showMmsFailed(app, from)
                }
            } catch (t: Throwable) {
                android.util.Log.e("SandeshMms", "failed to start MMS download", t)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

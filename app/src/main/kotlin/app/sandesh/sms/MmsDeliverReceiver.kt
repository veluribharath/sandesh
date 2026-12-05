package app.sandesh.sms

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import app.sandesh.core.mms.MessageType
import app.sandesh.core.mms.PduParser
import app.sandesh.notify.Notifications

/**
 * An MMS doesn't arrive whole. The carrier first sends a small "notification"
 * by WAP push saying where to download it; we then ask Android's MMS service to
 * fetch it over mobile data ([MmsDownloadedReceiver] gets the result).
 * The download goes through the phone's system service, so Sandesh still needs
 * no internet permission.
 */
class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val data = intent.getByteArrayExtra("data") ?: return
        val pdu = runCatching { PduParser.parse(data) }.getOrNull() ?: return
        if (pdu.headers.messageType != MessageType.NOTIFICATION_IND) return // e.g. delivery reports
        val location = pdu.headers.contentLocation ?: return
        val subId = subscriptionFrom(intent)

        // Unique even when two pushes arrive in the same millisecond.
        val name = "dl-${java.util.UUID.randomUUID()}.pdu"
        MmsFiles.pruneOld(context)
        val file = MmsFiles.newFile(context, name)
        file.createNewFile()
        val done = PendingIntent.getBroadcast(
            context, name.hashCode(),
            Intent(MmsDownloadedReceiver.ACTION, null, context, MmsDownloadedReceiver::class.java)
                .putExtra(MmsDownloadedReceiver.EXTRA_FILE, file.absolutePath)
                .putExtra(MmsDownloadedReceiver.EXTRA_SUB_ID, subId ?: -1)
                .putExtra(MmsDownloadedReceiver.EXTRA_FROM, pdu.headers.from),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
        )
        try {
            Radio.smsManager(context, subId)
                .downloadMultimediaMessage(context, location, MmsFiles.uriFor(context, file), null, done)
        } catch (e: Exception) {
            file.delete()
            Notifications.showMmsFailed(context, pdu.headers.from)
        }
    }
}

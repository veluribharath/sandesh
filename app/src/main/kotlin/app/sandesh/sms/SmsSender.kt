package app.sandesh.sms

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import app.sandesh.data.MessageStore

/**
 * Sends an SMS: saves it to the outbox, hands it to the phone's radio, and lets
 * [SendStatusReceiver] tick it as sent / delivered (or failed) afterwards.
 */
object SmsSender {

    fun send(context: Context, address: String, text: String, subId: Int? = null) {
        if (text.isBlank() || address.isBlank()) return
        val store = MessageStore(context)
        val sub = subId ?: SubscriptionManager.getDefaultSmsSubscriptionId().takeIf { it >= 0 }
        val uri = store.insertOutgoing(address, text, sub) ?: return

        val manager = smsManager(context, sub)
        val parts = manager.divideMessage(text) // long texts go out as several SMS
        val sent = ArrayList<PendingIntent>()
        val delivered = ArrayList<PendingIntent?>()
        parts.forEachIndexed { i, _ ->
            sent += statusIntent(context, SendStatusReceiver.ACTION_SENT, uri, i)
            // Ask for a delivery report only for the last part.
            delivered += if (i == parts.lastIndex) statusIntent(context, SendStatusReceiver.ACTION_DELIVERED, uri, i) else null
        }
        try {
            manager.sendMultipartTextMessage(address, null, parts, sent, delivered)
        } catch (e: Exception) {
            store.markFailed(uri)
        }
    }

    private fun statusIntent(context: Context, action: String, uri: Uri, part: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            (uri.lastPathSegment?.toIntOrNull() ?: 0) * 100 + part + (if (action == SendStatusReceiver.ACTION_DELIVERED) 50 else 0),
            Intent(action, uri, context, SendStatusReceiver::class.java),
            // Mutable: the radio adds the result (e.g. delivery report PDU) to this intent.
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
        )

    @Suppress("DEPRECATION")
    private fun smsManager(context: Context, subId: Int?): SmsManager = when {
        Build.VERSION.SDK_INT >= 31 -> {
            val base = context.getSystemService(SmsManager::class.java)
            if (subId != null) base.createForSubscriptionId(subId) else base
        }
        subId != null -> SmsManager.getSmsManagerForSubscriptionId(subId)
        else -> SmsManager.getDefault()
    }
}

package app.sandesh.sms

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SubscriptionManager
import app.sandesh.data.MessageStore

/**
 * Sends an SMS: saves it to the outbox, hands it to the phone's radio, and lets
 * [SendStatusReceiver] tick it as sent / delivered (or failed) afterwards.
 */
object SmsSender {

    /**
     * [replaces] is the id of a failed SMS this sends again. The new try is a new message, not the
     * old one changed back to "sending", so a late "failed" from the first try can't mark it.
     *
     * False if nothing was saved to send, so the words are not in the chat.
     */
    fun send(context: Context, address: String, text: String, subId: Int? = null, replaces: Long? = null): Boolean {
        if (text.isBlank() || address.isBlank()) return false
        val store = MessageStore(context)
        val sub = subId?.takeIf { it >= 0 } ?: SubscriptionManager.getDefaultSmsSubscriptionId().takeIf { it >= 0 }
        val uri = store.insertOutgoing(address, text, sub) ?: return false
        // The failed one goes only once the new one is saved, so the words are never lost.
        if (replaces != null && !runCatching { store.deleteFailed(replaces) }.getOrDefault(false)) {
            runCatching { context.contentResolver.delete(uri, null, null) }.onFailure { runCatching { store.markFailed(uri) } }
            return false
        }

        // Once it's in the outbox, any failure must turn it Failed, or it would show "sending" forever.
        try {
            val manager = Radio.smsManager(context, sub)
            val parts = manager.divideMessage(text) // long texts go out as several SMS
            val sent = ArrayList<PendingIntent>()
            val delivered = ArrayList<PendingIntent?>()
            parts.forEachIndexed { i, _ ->
                sent += statusIntent(context, SendStatusReceiver.ACTION_SENT, uri, i)
                // Ask for a delivery report only for the last part.
                delivered += if (i == parts.lastIndex) statusIntent(context, SendStatusReceiver.ACTION_DELIVERED, uri, i) else null
            }
            manager.sendMultipartTextMessage(address, null, parts, sent, delivered)
        } catch (e: Exception) {
            android.util.Log.w("SandeshSms", "SMS could not be handed to the radio", e)
            runCatching { store.markFailed(uri) }
        }
        return true
    }

    private fun statusIntent(context: Context, action: String, uri: Uri, part: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            (uri.lastPathSegment?.toIntOrNull() ?: 0) * 100 + part + (if (action == SendStatusReceiver.ACTION_DELIVERED) 50 else 0),
            Intent(action, uri, context, SendStatusReceiver::class.java),
            // Mutable: the radio adds the result (e.g. delivery report PDU) to this intent.
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
        )
}

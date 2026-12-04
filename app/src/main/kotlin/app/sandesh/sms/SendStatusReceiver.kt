package app.sandesh.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.sandesh.data.MessageStore

/** Gets told by the radio whether a sent SMS went out and whether it was delivered. */
class SendStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val uri = intent.data ?: return
        val store = MessageStore(context)
        when (intent.action) {
            ACTION_SENT ->
                if (resultCode == Activity.RESULT_OK) store.markSent(uri) else store.markFailed(uri)
            ACTION_DELIVERED ->
                store.markDelivered(uri, delivered = resultCode == Activity.RESULT_OK)
        }
    }

    companion object {
        const val ACTION_SENT = "app.sandesh.SMS_SENT"
        const val ACTION_DELIVERED = "app.sandesh.SMS_DELIVERED"
    }
}

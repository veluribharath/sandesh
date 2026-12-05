package app.sandesh.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.sandesh.data.Blocking
import app.sandesh.data.MessageStore
import app.sandesh.notify.Notifications

/**
 * Android delivers every incoming SMS here, and only here, once Sandesh is the
 * default SMS app. If we didn't save it, the message would be lost.
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return

        // Long SMS arrive in several parts; stitch them back together.
        val address = parts[0].displayOriginatingAddress.orEmpty()
        val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }
        val sentAt = parts[0].timestampMillis
        val subId = intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX",
            intent.getIntExtra("subscription", -1)).takeIf { it >= 0 }

        val pending = goAsync() // database write + notification off the main thread
        Thread {
            try {
                // Android normally drops blocked senders itself; this catches the rest
                // (e.g. some business sender names).
                if (Blocking.isBlocked(context, address)) return@Thread
                val store = MessageStore(context)
                store.insertIncoming(address, body, sentAt, subId)
                Notifications.showIncoming(context, address, body, store.threadIdFor(address))
                app.sandesh.data.OtpCleanupTask.run(context)
                app.sandesh.data.RecentlyDeleted.purge(context)
                // A new card statement may already be due within the reminder window.
                if (app.sandesh.core.AccountParser.parse(address, body)?.dueDate != null) app.sandesh.notify.BillReminders.check(context)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

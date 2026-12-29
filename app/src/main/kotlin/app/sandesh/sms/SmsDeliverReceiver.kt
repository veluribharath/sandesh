package app.sandesh.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.sandesh.core.AccountParser
import app.sandesh.data.Blocking
import app.sandesh.data.MaintenanceJobService
import app.sandesh.data.MessageStore
import app.sandesh.notify.Notifications
import app.sandesh.notify.VisibleChat

/**
 * Android delivers every incoming SMS here, and only here, once Sandesh is the
 * default SMS app. Kept razor-thin (block check -> save -> notify -> enqueue maintenance)
 * so SMS bursts never risk BroadcastReceiver ANRs.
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
        val subId = subscriptionFrom(intent)

        val pending = goAsync() // database write + notification off the main thread
        val app = context.applicationContext
        Thread {
            try {
                // Android normally drops blocked senders itself; this catches the rest
                // (e.g. some business sender names).
                if (Blocking.isBlocked(app, address)) return@Thread
                val store = MessageStore(app)
                val inserted = store.insertIncoming(address, body, sentAt, subId)
                val threadId = inserted?.let { store.threadIdOf(it) }
                    ?: runCatching { store.threadIdFor(address) }.getOrNull()
                if (threadId != null && VisibleChat.isShowing(threadId)) {
                    runCatching { store.markThreadRead(threadId) } // being read as it arrives
                } else if (threadId != null) {
                    Notifications.showIncoming(app, address, body, threadId, subId = subId)
                }
                val isStatement = AccountParser.parse(address, body)?.dueDate != null
                MaintenanceJobService.enqueue(app, checkBills = isStatement)
            } catch (t: Throwable) {
                android.util.Log.e("SandeshSms", "failed to handle incoming SMS", t)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

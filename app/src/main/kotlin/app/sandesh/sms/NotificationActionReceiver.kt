package app.sandesh.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import app.sandesh.data.MessageStore
import app.sandesh.notify.Notifications
import app.sandesh.settings.Prefs

/** Handles "Reply" and "Mark as read" on a message notification. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val threadId = intent.getLongExtra(EXTRA_THREAD_ID, -1)
        val address = intent.getStringExtra(EXTRA_ADDRESS) ?: return
        if (threadId < 0) return
        val subId = intent.getIntExtra(EXTRA_SUB_ID, -1).takeIf { it >= 0 }
            ?: Prefs.get(context).defaultSim.takeIf { it >= 0 }
        val action = intent.action ?: return
        val replyText = if (action == ACTION_REPLY) {
            RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notifications.KEY_REPLY)?.toString()
        } else null
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                val store = MessageStore(app)
                when (action) {
                    ACTION_REPLY -> {
                        if (!replyText.isNullOrBlank()) SmsSender.send(app, address, replyText, subId)
                        store.markThreadRead(threadId)
                    }
                    ACTION_MARK_READ -> store.markThreadRead(threadId)
                }
                Notifications.cancelThread(app, threadId)
            } catch (t: Throwable) {
                android.util.Log.w("SandeshNotify", "notification action failed", t)
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_REPLY = "app.sandesh.REPLY"
        const val ACTION_MARK_READ = "app.sandesh.MARK_READ"
        const val EXTRA_THREAD_ID = "thread_id"
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_SUB_ID = "sub_id"
    }
}

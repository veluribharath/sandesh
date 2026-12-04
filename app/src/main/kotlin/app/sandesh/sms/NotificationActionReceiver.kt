package app.sandesh.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import app.sandesh.data.MessageStore
import app.sandesh.notify.Notifications

/** Handles "Reply" and "Mark as read" on a message notification. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val threadId = intent.getLongExtra(EXTRA_THREAD_ID, -1)
        val address = intent.getStringExtra(EXTRA_ADDRESS) ?: return
        val pending = goAsync()
        Thread {
            try {
                val store = MessageStore(context)
                when (intent.action) {
                    ACTION_REPLY -> {
                        val text = RemoteInput.getResultsFromIntent(intent)
                            ?.getCharSequence(Notifications.KEY_REPLY)?.toString()
                        if (!text.isNullOrBlank()) SmsSender.send(context, address, text)
                        store.markThreadRead(threadId)
                    }
                    ACTION_MARK_READ -> store.markThreadRead(threadId)
                }
                NotificationManagerCompat.from(context).cancel(Notifications.idFor(threadId))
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
    }
}

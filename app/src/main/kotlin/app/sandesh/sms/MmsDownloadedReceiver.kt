package app.sandesh.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.sandesh.core.AttachmentLabel
import app.sandesh.core.mms.PduParser
import app.sandesh.data.MmsStore
import app.sandesh.notify.Notifications
import java.io.File

/** The MMS service finished downloading: save the MMS and notify. */
class MmsDownloadedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val file = File(intent.getStringExtra(EXTRA_FILE) ?: return)
        val subId = intent.getIntExtra(EXTRA_SUB_ID, -1).takeIf { it >= 0 }
        val ok = resultCode == Activity.RESULT_OK
        val pending = goAsync()
        Thread {
            try {
                val bytes = if (ok && file.exists()) file.readBytes() else null
                val pdu = bytes?.takeIf { it.isNotEmpty() }?.let { runCatching { PduParser.parse(it) }.getOrNull() }
                if (pdu == null) {
                    Notifications.showMmsFailed(context, intent.getStringExtra(EXTRA_FROM))
                    return@Thread
                }
                val h = pdu.headers
                val from = h.from ?: intent.getStringExtra(EXTRA_FROM) ?: ""
                val mine = OwnNumbers.get(context)
                // Everyone in the conversation except me: the sender plus, for a group, the other recipients.
                val others = (listOf(from) + h.to + h.cc)
                    .filter { it.isNotBlank() && !OwnNumbers.isMine(it, mine) }
                    .toMutableSet()
                if (h.to.size + h.cc.size <= 1) others.retainAll(setOf(from))
                if (others.isEmpty() && from.isNotBlank()) others += from
                if (others.isEmpty()) {
                    // No one to file it under (no sender, and every recipient is us).
                    Notifications.showMmsFailed(context, null)
                    return@Thread
                }

                val uri = MmsStore(context).insert(
                    box = Telephony.Mms.MESSAGE_BOX_INBOX,
                    from = from,
                    to = h.to + h.cc,
                    parts = pdu.parts,
                    participants = others,
                    sentDateSeconds = h.dateSeconds,
                    messageId = h.messageId,
                    transactionId = h.transactionId,
                    subject = h.subject,
                    subId = subId,
                )
                if (uri != null) {
                    val threadId = Telephony.Threads.getOrCreateThreadId(context, others)
                    val text = pdu.text.ifBlank { AttachmentLabel.of(pdu.attachments.map { it.contentType }).ifEmpty { "MMS" } }
                    Notifications.showIncoming(context, from, text, threadId, group = others.size > 1, chatAddress = others.joinToString(", "))
                }
            } finally {
                file.delete()
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION = "app.sandesh.MMS_DOWNLOADED"
        const val EXTRA_FILE = "file"
        const val EXTRA_SUB_ID = "sub_id"
        const val EXTRA_FROM = "from"
    }
}

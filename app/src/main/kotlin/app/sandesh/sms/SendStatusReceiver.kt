package app.sandesh.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsMessage
import app.sandesh.data.MessageStore

/**
 * Gets told by the radio whether a sent SMS went out and whether it was delivered.
 * For delivery reports, inspects the GSM/3GPP PDU status (not just RESULT_OK) so pending
 * or failed carrier delivery reports are never falsely marked delivered.
 */
class SendStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val uri = intent.data ?: return
        val action = intent.action ?: return
        val code = resultCode
        val pdu = intent.getByteArrayExtra("pdu")
        val format = intent.getStringExtra("format")
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                val store = MessageStore(app)
                when (action) {
                    ACTION_SENT ->
                        if (code == Activity.RESULT_OK) store.markSent(uri) else store.markFailed(uri)
                    ACTION_DELIVERED -> {
                        val status = if (code != Activity.RESULT_OK) {
                            Telephony.Sms.STATUS_FAILED
                        } else if (pdu != null) {
                            runCatching { SmsMessage.createFromPdu(pdu, format)?.status }.getOrNull()
                                ?: Telephony.Sms.STATUS_COMPLETE
                        } else {
                            Telephony.Sms.STATUS_COMPLETE
                        }
                        // GSM TP-ST: 0..31 = complete, 32..63 = temporary/pending, 64..127 = failed.
                        when {
                            status == Telephony.Sms.STATUS_COMPLETE || status in 0..31 -> store.markDelivered(uri, delivered = true)
                            status >= 64 -> store.markDelivered(uri, delivered = false)
                            // Pending (32..63): leave status pending until the final status report arrives.
                        }
                    }
                }
            } catch (t: Throwable) {
                android.util.Log.w("SandeshSms", "failed to update send status", t)
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_SENT = "app.sandesh.SMS_SENT"
        const val ACTION_DELIVERED = "app.sandesh.SMS_DELIVERED"
    }
}

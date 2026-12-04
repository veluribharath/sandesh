package app.sandesh.otp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.sandesh.core.OtpExtractor
import app.sandesh.core.SenderParser
import app.sandesh.core.Sender

/**
 * Android calls this for every new SMS (Google Messages still receives and stores it).
 * If it contains an OTP, we pop a notification with a Copy button.
 */
class IncomingSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return

        // Long SMS arrive in several parts; stitch them back together.
        val address = parts[0].displayOriginatingAddress.orEmpty()
        val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }

        val code = OtpExtractor.extract(body) ?: return
        val senderName = when (val s = SenderParser.parse(address)) {
            is Sender.Business -> s.entity
            else -> address
        }
        OtpNotifier.show(context, code, senderName)
    }
}

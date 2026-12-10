package app.sandesh.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsManager
import app.sandesh.core.mms.PduParser
import app.sandesh.data.MmsStore

/**
 * The MMS service reports whether our MMS went out. Inspects M-Send.conf [responseStatus]
 * (0x80 = OK) in addition to HTTP resultCode so carrier-rejected MMS are marked Failed.
 */
class MmsSentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val row = intent.data ?: return
        val app = context.applicationContext
        val fileName = intent.getStringExtra(EXTRA_FILE)
        val mmsData = intent.getByteArrayExtra(SmsManager.EXTRA_MMS_DATA)
        val httpOk = resultCode == Activity.RESULT_OK
        val pending = goAsync()
        Thread {
            try {
                val carrierOk = if (!httpOk) {
                    false
                } else if (mmsData != null && mmsData.isNotEmpty()) {
                    val status = runCatching { PduParser.parse(mmsData).headers.responseStatus }.getOrNull()
                    status == null || status == RESPONSE_STATUS_OK
                } else {
                    true
                }
                val box = if (carrierOk) Telephony.Mms.MESSAGE_BOX_SENT else MmsStore.BOX_FAILED
                runCatching { MmsStore(app).setBox(row, box) }
                MmsFiles.safeFile(app, fileName)?.delete()
            } catch (t: Throwable) {
                android.util.Log.w("SandeshMms", "failed to record MMS send status", t)
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION = "app.sandesh.MMS_SENT"
        const val EXTRA_FILE = "file"
        private const val RESPONSE_STATUS_OK = 0x80
    }
}

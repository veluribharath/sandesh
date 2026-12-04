package app.sandesh.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.sandesh.data.MmsStore
import java.io.File

/** The MMS service reports whether our MMS went out. */
class MmsSentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val row = intent.data ?: return
        val box = if (resultCode == Activity.RESULT_OK) Telephony.Mms.MESSAGE_BOX_SENT else MmsStore.BOX_FAILED
        MmsStore(context).setBox(row, box)
        intent.getStringExtra(EXTRA_FILE)?.let { File(it).delete() }
    }

    companion object {
        const val ACTION = "app.sandesh.MMS_SENT"
        const val EXTRA_FILE = "file"
    }
}

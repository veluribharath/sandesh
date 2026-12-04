package app.sandesh.sms

import android.content.Context
import android.os.Build
import android.telephony.SmsManager

/** The SmsManager for a given SIM (or the default one). Used for both SMS and MMS. */
object Radio {
    @Suppress("DEPRECATION")
    fun smsManager(context: Context, subId: Int?): SmsManager = when {
        Build.VERSION.SDK_INT >= 31 -> {
            val base = context.getSystemService(SmsManager::class.java)
            if (subId != null) base.createForSubscriptionId(subId) else base
        }
        subId != null -> SmsManager.getSmsManagerForSubscriptionId(subId)
        else -> SmsManager.getDefault()
    }
}

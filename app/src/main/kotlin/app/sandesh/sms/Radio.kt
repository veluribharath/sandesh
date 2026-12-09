package app.sandesh.sms

import android.content.Context
import android.os.Build
import android.telephony.SmsManager

/** The SmsManager for a given SIM (or the default one). Used for both SMS and MMS. */
object Radio {
    @Suppress("DEPRECATION")
    fun smsManager(context: Context, subId: Int?): SmsManager {
        val validSub = subId?.takeIf { it >= 0 }
        return when {
            Build.VERSION.SDK_INT >= 31 -> {
                val base = context.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
                if (validSub != null) base.createForSubscriptionId(validSub) else base
            }
            validSub != null -> SmsManager.getSmsManagerForSubscriptionId(validSub)
            else -> SmsManager.getDefault()
        }
    }
}

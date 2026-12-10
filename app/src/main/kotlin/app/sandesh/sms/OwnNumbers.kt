package app.sandesh.sms

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat

/** This phone's own numbers, so group MMS don't list "me" as a participant. Often unknown. */
object OwnNumbers {
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun get(context: Context): List<String> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE)
            != PackageManager.PERMISSION_GRANTED
        ) return emptyList()
        val sm = context.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
        return runCatching {
            sm.activeSubscriptionInfoList.orEmpty().mapNotNull { info ->
                val num = if (Build.VERSION.SDK_INT >= 33) {
                    runCatching { sm.getPhoneNumber(info.subscriptionId) }.getOrNull().takeUnless { it.isNullOrBlank() }
                        ?: info.number
                } else {
                    info.number
                }
                num?.takeIf { it.isNotBlank() }
            }
        }.getOrDefault(emptyList())
    }

    /** Compares the last 10 digits, so "+91 98765 43210" matches "9876543210". */
    fun isMine(address: String, mine: List<String>): Boolean {
        val a = address.filter { it.isDigit() }.takeLast(10)
        return a.length >= 7 && mine.any { it.filter { c -> c.isDigit() }.takeLast(10) == a }
    }
}

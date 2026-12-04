package app.sandesh.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat

data class Sim(val subId: Int, val label: String)

/** The phone's active SIMs, for the "send from SIM 1 / SIM 2" choice. */
@SuppressLint("MissingPermission")
fun activeSims(context: Context): List<Sim> {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE)
        != PackageManager.PERMISSION_GRANTED
    ) return emptyList()
    val sm = context.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
    return sm.activeSubscriptionInfoList.orEmpty().map {
        Sim(it.subscriptionId, "SIM ${it.simSlotIndex + 1} · ${it.displayName}")
    }
}

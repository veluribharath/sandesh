package app.sandesh.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Android requires a default SMS app to accept MMS (photos, group texts).
 * Downloading and showing MMS is a later milestone; until then this receiver
 * exists so Android lets Sandesh become the default app.
 * TODO(mms): parse the WAP push, download with SmsManager.downloadMultimediaMessage.
 */
class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}

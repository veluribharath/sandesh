package app.sandesh.testing

import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.telephony.SmsManager
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowSmsManager

/**
 * The phone's radio, for tests: records every SMS and MMS handed to any SmsManager (whichever SIM),
 * and can be told to refuse, the way a phone in flight mode or without a SIM throws.
 */
@Implements(SmsManager::class)
class RecordingSmsManager : ShadowSmsManager() {
    @RealObject private lateinit var real: SmsManager

    data class Text(val to: String, val parts: List<String>, val sent: List<PendingIntent>, val delivered: List<PendingIntent?>, val subId: Int)
    data class Mms(val pdu: Uri, val sent: PendingIntent?, val subId: Int)
    data class Download(val location: String, val file: Uri, val downloaded: PendingIntent?, val subId: Int)

    @Implementation
    override fun sendMultipartTextMessage(
        destinationAddress: String?, scAddress: String?, parts: ArrayList<String>?,
        sentIntents: ArrayList<PendingIntent>?, deliveryIntents: ArrayList<PendingIntent>?,
    ) {
        if (refuse) throw IllegalStateException("radio off (test)")
        texts += Text(destinationAddress!!, parts!!.toList(), sentIntents.orEmpty(), deliveryIntents.orEmpty(), subId())
    }

    @Implementation
    override fun sendMultimediaMessage(context: Context?, contentUri: Uri?, locationUrl: String?, configOverrides: Bundle?, sentIntent: PendingIntent?) {
        if (refuse) throw IllegalStateException("radio off (test)")
        mms += Mms(contentUri!!, sentIntent, subId())
    }

    @Implementation
    override fun downloadMultimediaMessage(context: Context?, locationUrl: String?, contentUri: Uri?, configOverrides: Bundle?, downloadedIntent: PendingIntent?) {
        if (refuse) throw IllegalStateException("radio off (test)")
        downloads += Download(locationUrl!!, contentUri!!, downloadedIntent, subId())
    }

    /** Like the real one for plain text: 160 characters fit one SMS, longer texts go 153 to a part. */
    @Implementation
    fun divideMessage(text: String?): ArrayList<String> {
        if (refuseToSplit) throw UnsupportedOperationException("Sms is not supported (test)")
        val t = text.orEmpty()
        return if (t.length <= 160) arrayListOf(t) else ArrayList(t.chunked(153))
    }

    // SmsManager.getSubscriptionId() asks the system for the default; the field is what was chosen.
    private fun subId(): Int = SmsManager::class.java.getDeclaredField("mSubId").apply { isAccessible = true }.getInt(real)

    companion object {
        val texts = java.util.Collections.synchronizedList(ArrayList<Text>())
        val mms = java.util.Collections.synchronizedList(ArrayList<Mms>())
        val downloads = java.util.Collections.synchronizedList(ArrayList<Download>())
        @Volatile var refuse = false
        /** Fail before sending, the way divideMessage does when the phone's SMS service is down. */
        @Volatile var refuseToSplit = false

        fun clear() {
            texts.clear(); mms.clear(); downloads.clear(); refuse = false; refuseToSplit = false
        }
    }
}

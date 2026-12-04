package app.sandesh.data

import android.content.Context
import android.provider.Telephony
import app.sandesh.core.Category
import app.sandesh.core.Classifier
import app.sandesh.core.Sms

/** An SMS together with the tab it was sorted into. */
data class SortedSms(val sms: Sms, val category: Category)

/**
 * Reads the phone's SMS inbox. Nothing is copied anywhere: we read straight from
 * Android's own SMS store every time, and sort in memory.
 */
class SmsRepository(private val context: Context) {

    fun loadInbox(limit: Int = 2000): List<SortedSms> {
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
        )
        val result = ArrayList<SortedSms>()
        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            projection,
            null,
            null,
            "${Telephony.Sms.DATE} DESC",
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(Telephony.Sms._ID)
            val addrCol = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val bodyCol = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val dateCol = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
            while (c.moveToNext() && result.size < limit) {
                val sms = Sms(
                    id = c.getLong(idCol),
                    address = c.getString(addrCol).orEmpty(),
                    body = c.getString(bodyCol).orEmpty(),
                    timestampMillis = c.getLong(dateCol),
                )
                result += SortedSms(sms, Classifier.classify(sms))
            }
        }
        return result
    }
}

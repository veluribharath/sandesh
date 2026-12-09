package app.sandesh.perf

import android.content.Context
import android.provider.Telephony
import app.sandesh.data.Contacts
import app.sandesh.data.MmsStore
import app.sandesh.data.SavedOverrides
import app.sandesh.data.SpamFilter
import app.sandesh.data.threadRecipients

/**
 * The inbox read as v0.9.1 did it (every column of the newest 8,000 SMS, bodies included), kept
 * only so the benchmark can compare old and new on the same phone and data. Debug builds only.
 */
object LegacyInbox {
    private class Row(val id: Long, val threadId: Long, val address: String, val body: String, val date: Long, val type: Int, val read: Boolean)

    fun conversations(context: Context, scanLimit: Int = 8000): Int {
        val overrides = SavedOverrides.get(context)
        val spam = SpamFilter.get(context)
        val latest = HashMap<Long, Row>()
        val unread = HashMap<Long, Int>()
        context.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.STATUS, Telephony.Sms.READ),
            null, null, "${Telephony.Sms.DATE} DESC",
        )?.use { c ->
            var n = 0
            while (n < scanLimit && c.moveToNext()) {
                n++
                val m = Row(c.getLong(0), c.getLong(1), c.getString(2).orEmpty(), c.getString(3).orEmpty(), c.getLong(4), c.getInt(5), c.getInt(7) == 1)
                if (m.threadId !in latest) latest[m.threadId] = m
                if (m.type == Telephony.Sms.MESSAGE_TYPE_INBOX && !m.read) unread[m.threadId] = (unread[m.threadId] ?: 0) + 1
            }
        }
        MmsStore(context).rows(null, null, limit = 2000)
        val recipients = threadRecipients(context)
        // v0.9.1 also cleared the contact cache on every resume, then looked names up while drawing.
        return latest.values.sortedByDescending { it.date }.count { m ->
            val address = recipients[m.threadId]?.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: m.address
            overrides.classify(address, m.body)
            overrides.forAddress(address)
            spam.verdict(address, m.body, incoming = m.type == Telephony.Sms.MESSAGE_TYPE_INBOX)
            address.split(", ").forEach { Contacts.displayName(context, it) }
            true
        }
    }
}

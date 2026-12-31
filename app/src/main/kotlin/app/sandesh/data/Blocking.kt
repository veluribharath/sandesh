package app.sandesh.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.BlockedNumberContract
import android.telecom.TelecomManager
import app.sandesh.core.SenderKey

/**
 * People and short codes go on Android's own blocked-numbers list, shared with the Phone app. Once
 * a sender is on it, Android drops their SMS before Sandesh ever sees them.
 * Only the default SMS app (or dialer) may change this list.
 *
 * Businesses don't: the list matches one exact sender ID, so the others would still get through,
 * and it would drop a bank's OTPs from that ID with no trace. [SpamFilter.block] keeps those.
 */
object Blocking {
    /** Returns false if Android refused (e.g. blocking isn't allowed for this user or work profile). */
    fun block(context: Context, address: String): Boolean {
        if (!SpamFilter.isBusiness(address)) return blockNumber(context, address)
        SpamFilter.get(context).block(address)
        // An older block of one of its IDs would keep dropping OTPs, and outlive an unblock here.
        removeFromPhoneList(context, address)
        return true
    }

    private fun removeFromPhoneList(context: Context, address: String) {
        runCatching {
            if (!BlockedNumberContract.canCurrentUserBlockNumbers(context)) return // a work profile, say
            val key = SenderKey.of(address)
            val table = BlockedNumberContract.BlockedNumbers.CONTENT_URI
            val columns = arrayOf(BlockedNumberContract.BlockedNumbers.COLUMN_ID, BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER)
            val ids = ArrayList<Long>()
            context.contentResolver.query(table, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) if (SenderKey.of(c.getString(1).orEmpty()) == key) ids += c.getLong(0)
            }
            ids.forEach { context.contentResolver.delete(ContentUris.withAppendedId(table, it), null, null) }
        }.onFailure { android.util.Log.w("SandeshBlock", "couldn't tidy the phone's block list", it) }
    }

    private fun blockNumber(context: Context, address: String): Boolean = runCatching {
        if (!BlockedNumberContract.canCurrentUserBlockNumbers(context)) return false
        context.contentResolver.insert(
            BlockedNumberContract.BlockedNumbers.CONTENT_URI,
            ContentValues().apply { put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, address) },
        ) != null
    }.getOrDefault(false)

    fun isBlocked(context: Context, address: String): Boolean =
        runCatching { BlockedNumberContract.isBlocked(context, address) }.getOrDefault(false)

    /** The system "Blocked numbers" screen, where the user can review and unblock. */
    fun manageIntent(context: Context): Intent? =
        context.getSystemService(TelecomManager::class.java)?.createManageBlockedNumbersIntent()
}

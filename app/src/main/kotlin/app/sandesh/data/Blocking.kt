package app.sandesh.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.BlockedNumberContract
import android.telecom.TelecomManager

/**
 * Uses Android's own blocked-numbers list, shared with the Phone app. Once a
 * sender is on it, Android drops their SMS before Sandesh ever sees them.
 * Only the default SMS app (or dialer) may change this list.
 */
object Blocking {
    /** Returns false if Android refused (e.g. blocking isn't allowed for this user or work profile). */
    fun block(context: Context, address: String): Boolean = runCatching {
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

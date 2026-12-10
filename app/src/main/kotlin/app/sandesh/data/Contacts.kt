package app.sandesh.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import app.sandesh.core.Sender
import app.sandesh.core.SenderNames
import app.sandesh.core.SenderParser
import java.util.concurrent.ConcurrentHashMap

/** Turns "+919876543210" into "Amma", and "AX-HDFCBK-S" into "HDFCBK". */
object Contacts {
    private val cache = ConcurrentHashMap<String, String>()

    fun displayName(context: Context, address: String): String {
        cache[address]?.let { return it }
        val name = when (val s = SenderParser.parse(address)) {
            is Sender.Business -> SenderNames.friendly(s.entity)
            is Sender.Person -> lookup(context, address) ?: address
            is Sender.Agent -> s.name
            is Sender.Unknown -> address
        }
        cache[address] = name
        return name
    }

    /** True when this number is saved in the phone's contacts. */
    fun isSaved(context: Context, address: String): Boolean =
        SenderParser.parse(address) is Sender.Person && displayName(context, address) != address

    fun clearCache() = cache.clear()

    @Volatile private var hadPermission: Boolean? = null

    /**
     * Forgets cached names when Contacts access was granted or taken away (say, in Android's
     * Settings) since the names were looked up. Returns true when it did.
     */
    fun refreshIfPermissionChanged(context: Context): Boolean {
        val now = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val before = hadPermission
        hadPermission = now
        if (before == null || before == now) return false
        cache.clear()
        return true
    }

    /** Fixed names, for screenshot tests that have no contacts database. */
    fun preload(names: Map<String, String>) = cache.putAll(names)

    private fun lookup(context: Context, number: String): String? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return context.contentResolver.query(
            uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }
}

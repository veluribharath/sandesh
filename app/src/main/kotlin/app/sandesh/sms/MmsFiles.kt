package app.sandesh.sms

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Android's MMS service runs in the phone's own process. It reads the MMS we send,
 * and writes the MMS it downloads, through a file we share with it via FileProvider.
 */
object MmsFiles {
    private const val AUTHORITY_SUFFIX = ".mmsfiles"

    private fun dir(context: Context): File = File(context.cacheDir, "mms").apply { mkdirs() }

    fun newFile(context: Context, name: String): File = File(dir(context), name)

    /**
     * Resolves [nameOrPath] strictly inside `cacheDir/mms`, rejecting any path traversal
     * (defense-in-depth for filenames carried across mutable MMS PendingIntents).
     */
    fun safeFile(context: Context, nameOrPath: String?): File? {
        if (nameOrPath.isNullOrBlank()) return null
        val name = File(nameOrPath).name
        if (name.isEmpty() || name == "." || name == ".." || '/' in name || '\\' in name) return null
        val root = dir(context).canonicalFile
        val candidate = File(root, name).canonicalFile
        return candidate.takeIf { it.parentFile == root }
    }

    /** Deletes leftover files older than a day: a receiver that never fired leaves its file behind. */
    fun pruneOld(context: Context) {
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        dir(context).listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
    }

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
}

/** The SIM to use: the one the message came in on, or the phone's default for SMS. */
fun subscriptionFrom(intent: android.content.Intent): Int? =
    intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", intent.getIntExtra("subscription", -1))
        .takeIf { it >= 0 }

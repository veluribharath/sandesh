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

    fun newFile(context: Context, name: String): File =
        File(context.cacheDir, "mms").apply { mkdirs() }.resolve(name)

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
}

/** The SIM to use: the one the message came in on, or the phone's default for SMS. */
fun subscriptionFrom(intent: android.content.Intent): Int? =
    intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", intent.getIntExtra("subscription", -1))
        .takeIf { it >= 0 }

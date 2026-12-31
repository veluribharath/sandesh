package app.sandesh.sms

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SubscriptionManager
import androidx.exifinterface.media.ExifInterface
import app.sandesh.core.mms.Charsets
import app.sandesh.core.mms.MmsPart
import app.sandesh.core.mms.PduComposer
import app.sandesh.data.Message
import app.sandesh.data.MmsStore
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * Sends an MMS: a photo, and/or a message to several people at once (group).
 * Steps: build the parts, save to the outbox, encode the binary PDU, and hand it
 * to Android's MMS service. [MmsSentReceiver] moves it to Sent (or Failed).
 */
object MmsSender {
    /** Most Indian carriers reject MMS above ~300 KB, so photos are shrunk to fit. */
    private const val MAX_IMAGE_BYTES = 280 * 1024

    /** False if nothing was saved to send, so the words are not in the chat. */
    fun send(context: Context, recipients: List<String>, text: String, image: Uri?, subId: Int? = null): Boolean {
        if (recipients.isEmpty() || (text.isBlank() && image == null)) return false
        val parts = ArrayList<MmsPart>()
        if (text.isNotBlank()) parts += MmsPart("text/plain", text.toByteArray(), Charsets.UTF8, "text.txt", "text")
        if (image != null) {
            val photo = shrinkImage(context, image)
            // Never send the words without the photo the person picked: tell them instead.
            if (photo == null) {
                toast(context, "Couldn't attach that photo")
                return false
            }
            parts += MmsPart("image/jpeg", photo, name = "photo.jpg", contentId = "photo")
        }
        return dispatch(context, recipients, parts, subId)
    }

    /** Sends a failed MMS again, with the words and photo saved in it. The new try replaces the failed one. */
    fun resend(context: Context, recipients: List<String>, failed: Message, subId: Int? = null) {
        val parts = ArrayList<MmsPart>()
        if (failed.body.isNotBlank()) parts += MmsPart("text/plain", failed.body.toByteArray(), Charsets.UTF8, "text.txt", "text")
        failed.attachments.forEachIndexed { i, a ->
            // Already shrunk to fit when it was first sent.
            val data = runCatching { context.contentResolver.openInputStream(a.uri)?.use { it.readBytes() } }.getOrNull()
            // As in send(): never the words without the photo.
            if (data == null || data.isEmpty()) {
                // Unless the photo went with the failed message: a first tap is sending it already.
                if (MmsStore(context).isFailed(failed.id)) toast(context, "Couldn't read that photo to send it again")
                return
            }
            val n = if (i == 0) "" else "${i + 1}"
            val name = if (a.isImage) "photo$n.${a.contentType.substringBefore(';').trim().substringAfter('/').replace("jpeg", "jpg")}" else "file${i + 1}"
            parts += MmsPart(a.contentType, data, name = name, contentId = name.substringBefore('.'))
        }
        dispatch(context, recipients, parts, subId, replaces = failed.id)
    }

    private fun toast(context: Context, text: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun dispatch(context: Context, recipients: List<String>, parts: List<MmsPart>, subId: Int?, replaces: Long? = null): Boolean {
        if (recipients.isEmpty() || parts.isEmpty()) return false
        val sub = subId?.takeIf { it >= 0 } ?: SubscriptionManager.getDefaultSmsSubscriptionId().takeIf { it >= 0 }
        val transactionId = UUID.randomUUID().toString().replace("-", "").take(16)
        val store = MmsStore(context)
        val row = store.insert(
            box = Telephony.Mms.MESSAGE_BOX_OUTBOX,
            from = null,
            to = recipients,
            parts = parts,
            participants = recipients.toSet(),
            transactionId = transactionId,
            subId = sub,
        ) ?: return false
        // The failed one goes only once the new one is saved, so nothing is lost.
        if (replaces != null && !runCatching { store.deleteFailed(replaces) }.getOrDefault(false)) {
            runCatching { context.contentResolver.delete(row, null, null) }.onFailure { runCatching { store.setBox(row, MmsStore.BOX_FAILED) } }
            return false
        }

        val fileName = "send-$transactionId.pdu"
        var file: java.io.File? = null
        // Once it's in the outbox, any failure must turn it Failed, or it would show "sending" forever.
        try {
            MmsFiles.pruneOld(context)
            file = MmsFiles.newFile(context, fileName)
            file.writeBytes(PduComposer.sendReq(recipients, parts, transactionId))
            val sent = PendingIntent.getBroadcast(
                context, transactionId.hashCode(),
                Intent(MmsSentReceiver.ACTION, row, context, MmsSentReceiver::class.java)
                    .putExtra(MmsSentReceiver.EXTRA_FILE, fileName),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
            )
            Radio.smsManager(context, sub).sendMultimediaMessage(context, MmsFiles.uriFor(context, file), null, null, sent)
        } catch (e: Exception) {
            android.util.Log.w("SandeshMms", "MMS could not be handed to the radio", e)
            runCatching { store.setBox(row, MmsStore.BOX_FAILED) }
            file?.delete()
        }
        return true
    }

    private fun applyExifRotation(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }

    /**
     * Scale down and re-compress until the JPEG fits the carrier limit.
     * Returns null when the photo can't be read, or can't be made small enough.
     */
    private fun shrinkImage(context: Context, uri: Uri): ByteArray? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null
        else {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            }?.let { decoded ->
                // Phone cameras often save photos sideways plus an "orientation" tag. Re-encoding
                // drops the tag, so rotate the pixels first or the recipient sees it sideways.
                val rotated = applyExifRotation(context, uri, decoded)
                if (rotated !== decoded) decoded.recycle()
                compressToFit(rotated)
            }
        }
    } catch (e: Exception) {
        null // unreadable or vanished file, out of memory for a huge photo, ...
    } catch (e: OutOfMemoryError) {
        null
    }

    private fun compressToFit(start: Bitmap): ByteArray? {
        var current = start
        var quality = 85
        try {
            while (true) {
                val out = ByteArrayOutputStream()
                current.compress(Bitmap.CompressFormat.JPEG, quality, out)
                if (out.size() <= MAX_IMAGE_BYTES) return out.toByteArray()
                if (quality > 50) { quality -= 15; continue }
                // Shrink by the longer side, so a very tall or very wide photo keeps shrinking too.
                if (maxOf(current.width, current.height) <= 160) return null
                val w = maxOf(1, current.width * 3 / 4)
                val h = maxOf(1, current.height * 3 / 4)
                val smaller = Bitmap.createScaledBitmap(current, w, h, true)
                if (smaller !== current) current.recycle()
                current = smaller
            }
        } finally {
            current.recycle()
        }
    }
}

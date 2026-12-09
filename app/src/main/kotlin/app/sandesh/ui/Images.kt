package app.sandesh.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Loads a photo (from an MMS or the gallery) at a size that fits the screen. */
@Composable
fun rememberImage(uri: Uri, maxPx: Int = 900): State<ImageBitmap?> {
    val context = LocalContext.current
    val key = "$maxPx:$uri"
    // A photo scrolled back into view comes from memory instead of being decoded again.
    return produceState(cache.get(key), uri, maxPx) {
        if (value == null) value = withContext(Dispatchers.IO) {
            runCatching { decode(context, uri, maxPx) }.getOrNull()?.also { cache.put(key, it) }
        }
    }
}

/** Recently shown photos, up to about 24 MB. */
private val cache = object : android.util.LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

private fun decode(context: Context, uri: Uri, maxPx: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxPx) sample *= 2
    return context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    }?.asImageBitmap()
}

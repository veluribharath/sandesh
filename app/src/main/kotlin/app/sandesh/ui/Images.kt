package app.sandesh.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Loading state for an MMS / gallery photo so decode failures never spin forever. */
sealed interface ImageLoadState {
    data object Loading : ImageLoadState
    data class Loaded(val bitmap: ImageBitmap) : ImageLoadState
    data object Failed : ImageLoadState
}

private object ImageCache {
    // Keep up to 16 MB of decoded chat thumbnails in RAM so scrolling never re-decodes from disk.
    private val cache = object : LruCache<String, ImageBitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }

    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, bmp: ImageBitmap) { cache.put(key, bmp) }
}

/** Loads a photo (from an MMS or the gallery) with LRU memory caching and EXIF orientation. */
@Composable
fun rememberImageState(uri: Uri, maxPx: Int = 900): State<ImageLoadState> {
    val context = LocalContext.current
    val safeMax = maxPx.coerceAtLeast(64)
    val key = "$uri@$safeMax"
    val initial: ImageLoadState = ImageCache.get(key)?.let { ImageLoadState.Loaded(it) } ?: ImageLoadState.Loading
    return produceState(initial, uri, safeMax) {
        ImageCache.get(key)?.let {
            value = ImageLoadState.Loaded(it)
            return@produceState
        }
        value = ImageLoadState.Loading
        val bmp = withContext(Dispatchers.IO) { runCatching { decode(context, uri, safeMax) }.getOrNull() }
        if (bmp != null) {
            ImageCache.put(key, bmp)
            value = ImageLoadState.Loaded(bmp)
        } else {
            value = ImageLoadState.Failed
        }
    }
}

/** Convenience wrapper returning the bitmap or null. */
@Composable
fun rememberImage(uri: Uri, maxPx: Int = 900): State<ImageBitmap?> {
    val state = rememberImageState(uri, maxPx)
    return androidx.compose.runtime.remember(state) {
        androidx.compose.runtime.derivedStateOf { (state.value as? ImageLoadState.Loaded)?.bitmap }
    }
}

private fun decode(context: Context, uri: Uri, maxPx: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxPx) sample *= 2
    val raw = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val oriented = applyExifOrientation(context, uri, raw)
    if (oriented !== raw) raw.recycle()
    return oriented.asImageBitmap()
}

private fun applyExifOrientation(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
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

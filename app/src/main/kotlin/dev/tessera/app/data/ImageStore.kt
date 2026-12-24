package dev.tessera.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import dev.tessera.core.FetchResult
import dev.tessera.core.LOCAL_IMAGE_PREFIX
import dev.tessera.core.RestFetcher
import dev.tessera.core.sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID

/** Photos for widgets, stored already scaled down to a size RemoteViews can carry. */
class ImageStore(private val context: Context, private val fetcher: RestFetcher) {
    private val _version = MutableStateFlow(0)

    /** Changes whenever a file does, so that whoever shows an image knows to load it again. */
    val version: StateFlow<Int> = _version.asStateFlow()

    /** Names come from templates, so they are hashed rather than used as file names. */
    private fun file(image: String): File {
        val directory = if (image.startsWith(LOCAL_IMAGE_PREFIX)) File(context.filesDir, "photos") else File(context.cacheDir, "photos")
        return File(directory, sha256(image) + ".jpg")
    }

    suspend fun load(image: String): Bitmap? = withContext(Dispatchers.IO) {
        file(image).takeIf(File::exists)?.let { BitmapFactory.decodeFile(it.path) }
    }

    /** Returns false when the image could not be fetched. Photos picked on the device never need it. */
    suspend fun refresh(image: String, force: Boolean): Boolean {
        if (image.startsWith(LOCAL_IMAGE_PREFIX)) return true
        val file = file(image)
        if (!force && System.currentTimeMillis() - file.lastModified() < MAX_AGE_MILLIS) return true
        val result = fetcher.fetch(image, maxBytes = RestFetcher.MAX_IMAGE_BYTES)
        return result is FetchResult.Success && store(result.body, file)
    }

    /** Copies a picked photo into the app and returns the name to use for it in a template. */
    suspend fun import(uri: Uri): String? {
        val image = LOCAL_IMAGE_PREFIX + UUID.randomUUID()
        val bytes = withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (e: IOException) {
                Log.w(TAG, "Could not read the picked photo", e)
                null
            }
        }
        return image.takeIf { bytes != null && store(bytes, file(image)) }
    }

    private suspend fun store(bytes: ByteArray, file: File): Boolean = withContext(Dispatchers.IO) {
        try {
            val bitmap = decode(bytes) ?: return@withContext false
            file.parentFile?.mkdirs()
            // Written beside the target and then moved, so a widget never reads half a file.
            val partial = File(file.path + "." + UUID.randomUUID())
            partial.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            partial.renameTo(file).also { if (it) _version.update { version -> version + 1 } }
        } catch (e: IOException) {
            Log.w(TAG, "Could not store the photo", e)
            false
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Also applies the rotation that cameras record beside the picture.
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = MAX_PIXELS.toFloat() / maxOf(info.size.width, info.size.height)
                if (scale < 1) {
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt().coerceAtLeast(1),
                        (info.size.height * scale).toInt().coerceAtLeast(1),
                    )
                }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_PIXELS) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private companion object {
        const val TAG = "ImageStore"

        /** A widget update may carry about 1.5 screens of pixels, across all of its sizes. */
        const val MAX_PIXELS = 900
        const val MAX_AGE_MILLIS = 24 * 60 * 60_000L
    }
}

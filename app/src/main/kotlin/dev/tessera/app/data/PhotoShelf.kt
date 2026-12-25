package dev.tessera.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/** Small copies of the photos that somebody picked, because Android lets an app see the real ones only for a short time. */
class PhotoShelf(private val context: Context) {
    private val folder = File(context.filesDir, "photos")

    /** Returns the address of the copy for a drawing, or null for a file that is no picture. */
    suspend fun add(photo: Uri): String? = withContext(Dispatchers.IO) {
        try {
            val bitmap = read(photo, LARGEST) ?: return@withContext null
            folder.mkdirs()
            val name = "${UUID.randomUUID()}.jpg"
            File(folder, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
            "photo:$name"
        } catch (_: IOException) {
            null
        }
    }

    /** The longer side of what it returns has at most as many pixels as [largest]. */
    @Throws(IOException::class)
    fun read(photo: Uri, largest: Float): Bitmap? {
        fun scale(width: Int, height: Int) = (largest / max(width, height)).coerceAtMost(1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, photo)) { decoder, info, _ ->
                val scale = scale(info.size.width, info.size.height)
                decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(photo)?.use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = Integer.highestOneBit((1 / scale(options.outWidth, options.outHeight)).toInt().coerceAtLeast(1))
        val bitmap = context.contentResolver.openInputStream(photo)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        // Cameras save a picture as it was held, and which way is up beside it.
        val turn = when (context.contentResolver.openInputStream(photo)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) }) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val place = Matrix().apply { scale(bitmap.width, bitmap.height).let { postScale(it, it) }; postRotate(turn) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, place, true)
    }

    /** Deletes the copies that are in none of the [answers] any more. A new one may be waiting for its answer to be saved. */
    suspend fun keepOnly(answers: List<JsonElement>) = withContext(Dispatchers.IO) {
        val used = answers.filterIsInstance<JsonArray>().flatten().filterIsInstance<JsonPrimitive>().map { it.content.substringAfter(':') }.toSet()
        val yesterday = System.currentTimeMillis() - 24 * 60 * 60 * 1000
        folder.listFiles().orEmpty().filter { it.name !in used && it.lastModified() < yesterday }.forEach(File::delete)
    }

    private companion object {
        /** In pixels, of the longer side. */
        const val LARGEST = 1080f
        const val QUALITY = 88
    }
}

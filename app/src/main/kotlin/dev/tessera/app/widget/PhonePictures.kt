package dev.tessera.app.widget

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import dev.tessera.app.data.MusicReader
import dev.tessera.core.motion.Icons
import dev.tessera.core.motion.Picture
import dev.tessera.core.motion.Pictures
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The photos that somebody picked, the cover of what plays and the icons of their apps, as small as they are shown. An address
 * is `photo:` or `cover:` with the name of a file, `icon:` or `glyph:` with an app, or one of those with `sample:`.
 */
class PhonePictures(private val context: Context) {
    private val known = object : LruCache<String, Picture>(MEMORY) {
        override fun sizeOf(key: String, value: Picture) = value.bytes.size
    }

    /** What a drawing takes its pictures from. With a [share] below 1 they are less sharp, and take up less. */
    fun sharp(share: Float = 1f) = Pictures { address, width, height, tint ->
        val density = context.resources.displayMetrics.density * share
        val pixels = min(1f, LARGEST / (max(width, height) * density))
        val across = (width * density * pixels).roundToInt().coerceAtLeast(1)
        val down = (height * density * pixels).roundToInt().coerceAtLeast(1)
        val key = "$address $across $down $tint"
        known[key] ?: draw(address, across, down, tint)?.also { known.put(key, it) }
    }

    /** Null for one that is no longer there, such as the icon of an app that was removed. */
    private fun draw(address: String, width: Int, height: Int, tint: Int?): Picture? {
        val (kind, name) = address.substringBefore(':') to address.substringAfter(':')
        return when {
            kind == "sample" -> photo(width, height, tint) { context.assets.open("samples/$name.webp") }
            kind == "photo" -> photo(width, height, tint) { File(folder(context), name).inputStream() }
            kind == "cover" -> photo(width, height, tint) { File(MusicReader.folder(context), name).inputStream() }
            kind != "icon" && kind != "glyph" -> null
            name.startsWith("sample:") -> paint(width, height) { sampleIcon(name.substringAfter(':'), it, tint.takeIf { kind == "glyph" }) }
            else -> icon(name)?.let { icon -> paint(width, height) { appIcon(icon, it, tint.takeIf { kind == "glyph" }) } }
        }
    }

    private fun icon(app: String): Drawable? = try {
        ComponentName.unflattenFromString(app)?.let(context.packageManager::getActivityIcon)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun paint(width: Int, height: Int, draw: Canvas.(size: Float) -> Unit): Picture {
        val bitmap = createBitmap(width, height)
        val size = min(width, height).toFloat()
        Canvas(bitmap).withTranslation((width - size) / 2, (height - size) / 2) { draw(size) }
        return bitmap.pack(isExact = true)
    }

    private fun Canvas.appIcon(icon: Drawable, size: Float, tint: Int?) {
        val whole = size.roundToInt()
        val single = if (tint != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) (icon as? AdaptiveIconDrawable)?.monochrome else null
        val drawable = (single ?: icon).mutate()
        // Only the middle of a layer is meant to be seen.
        if (single != null) drawable.setBounds(-whole / 4, -whole / 4, whole + whole / 4, whole + whole / 4) else drawable.setBounds(0, 0, whole, whole)
        if (single != null) drawable.colorFilter = PorterDuffColorFilter(tint!!, PorterDuff.Mode.SRC_IN)
        // One without a single-coloured layer becomes shades of that colour.
        else if (tint != null) drawable.colorFilter = ColorMatrixColorFilter(shades(tint))
        drawable.draw(this)
    }

    private fun shades(tint: Int) = ColorMatrix().apply {
        setSaturation(0f)
        postConcat(ColorMatrix().apply { setScale(Color.red(tint) / 255f, Color.green(tint) / 255f, Color.blue(tint) / 255f, Color.alpha(tint) / 255f) })
    }

    private fun Canvas.sampleIcon(name: String, size: Float, tint: Int?) {
        val (sign, color) = SAMPLES[name] ?: SAMPLES.values.first()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (tint == null) {
            paint.color = color
            drawCircle(size / 2, size / 2, size / 2, paint)
        }
        paint.color = tint ?: Color.WHITE
        val share = if (tint == null) 0.56f else 0.72f
        withTranslation(size * (1 - share) / 2, size * (1 - share) / 2) {
            withScale(size * share / Icons.GRID, size * share / Icons.GRID) { drawPath(outline(sign), paint) }
        }
    }

    private fun outline(sign: String): Path = PathParser.createPathFromPathData(Icons.path(sign))

    companion object {
        /** In pixels, of the longer side. More cannot be seen on a home screen. */
        private const val LARGEST = 720f
        private const val MEMORY = 6 * 1024 * 1024
        private const val QUALITY = 80

        /** Where the photos are that somebody picked for a widget. */
        fun folder(context: Context) = File(context.filesDir, "photos")

        private val SAMPLES = mapOf(
            "phone" to ("phone" to 0xFF2E9E6B.toInt()), "messages" to ("message" to 0xFF3D7BF0.toInt()), "camera" to ("camera" to 0xFF5B5F73.toInt()),
            "music" to ("music" to 0xFFE2566E.toInt()), "maps" to ("location" to 0xFF1D9A8A.toInt()), "mail" to ("mail" to 0xFFE0772F.toInt()),
            "calendar" to ("calendar" to 0xFF4B63D6.toInt()), "browser" to ("globe" to 0xFF2A8FC4.toInt()), "photos" to ("photo" to 0xFFB65BD0.toInt()),
            "notes" to ("note" to 0xFFD9A21B.toInt()), "clock" to ("clock" to 0xFF3A3F58.toInt()), "shop" to ("store" to 0xFFC2475B.toInt()),
        )

        /** Fills [width] and [height] and leaves out what is too much of it at two sides. */
        internal fun photo(width: Int, height: Int, tint: Int?, open: () -> InputStream): Picture? {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val bitmap = try {
                open().use { BitmapFactory.decodeStream(it, null, options) }
                if (options.outWidth <= 0 || options.outHeight <= 0) return null
                val times = min(options.outWidth / width, options.outHeight / height).coerceAtLeast(1)
                options.inJustDecodeBounds = false
                options.inSampleSize = Integer.highestOneBit(times)
                open().use { BitmapFactory.decodeStream(it, null, options) }
            } catch (_: java.io.IOException) {
                null
            } ?: return null
            val scale = max(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
            val result = createBitmap(width, height)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            if (tint != null) paint.colorFilter = ColorMatrixColorFilter(
                ColorMatrix().apply {
                    setSaturation(0f)
                    postConcat(ColorMatrix().apply { setScale(Color.red(tint) / 255f, Color.green(tint) / 255f, Color.blue(tint) / 255f, 1f) })
                },
            )
            val place = Matrix().apply { setRectToRect(RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat()), RectF(0f, 0f, bitmap.width * scale, bitmap.height * scale), Matrix.ScaleToFit.FILL) }
            place.postTranslate((width - bitmap.width * scale) / 2, (height - bitmap.height * scale) / 2)
            Canvas(result).drawBitmap(bitmap, place, paint)
            return result.pack(isExact = false)
        }

        @Suppress("DEPRECATION")
        private fun Bitmap.pack(isExact: Boolean): Picture {
            val bytes = ByteArrayOutputStream()
            when {
                isExact -> compress(Bitmap.CompressFormat.PNG, 100, bytes)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, bytes)
                else -> compress(Bitmap.CompressFormat.WEBP, QUALITY, bytes)
            }
            return Picture(bytes.toByteArray(), width, height)
        }
    }
}

package dev.tessera.app

import android.content.ContentProvider
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException

/** An app that has pictures and lets others see them. */
class OtherApp : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(address: Uri, mode: String): ParcelFileDescriptor {
        val file = File(context!!.cacheDir, "other-${address.lastPathSegment}")
        if (!file.exists()) throw FileNotFoundException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(address: Uri) = "image/jpeg"
    override fun query(address: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?) = null
    override fun insert(address: Uri, values: ContentValues?) = null
    override fun delete(address: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(address: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object {
        /** A photo of the sun over hills, as a camera saves it: with the place where it was taken. */
        fun photo(width: Int = 3000, height: Int = 2000): Uri {
            val provider = Robolectric.buildContentProvider(OtherApp::class.java).create("other.app").get()
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).run {
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                drawColor(Color.rgb(250, 214, 190))
                drawCircle(width * 0.65f, height * 0.4f, height * 0.2f, paint.apply { color = Color.rgb(238, 123, 77) })
                drawCircle(width * 0.2f, height * 1.5f, height * 0.95f, paint.apply { color = Color.rgb(169, 180, 204) })
                drawCircle(width * 0.8f, height * 1.6f, height * 0.9f, paint.apply { color = Color.rgb(51, 80, 122) })
            }
            val file = File(provider.context!!.cacheDir, "other-photo")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_GPS_LATITUDE, "18/1,31/1,0/1")
                setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
                saveAttributes()
            }
            return Uri.parse("content://other.app/photo")
        }
    }
}

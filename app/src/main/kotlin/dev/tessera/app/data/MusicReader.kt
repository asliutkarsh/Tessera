package dev.tessera.app.data

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import androidx.core.app.NotificationManagerCompat
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** How things stand with Tessera Now Playing, the app in `:music`. */
enum class AddOn { MISSING, OFF, ON }

/**
 * The `music` source. Android tells only apps with access to notifications what plays, and Tessera must never ask for that,
 * because Play Protect then blocks its APK in some countries. So an app of its own has the access, and answers here.
 */
class MusicReader(private val context: Context) {
    private val folder = folder(context)

    fun read(): JsonObject {
        val rows = if (addOn(context) == AddOn.MISSING) null else ask()
        if (rows == null) {
            keep(null)
            throw UnavailableException("Tessera needs its add-on to know what is playing")
        }
        return rows.use { if (it.moveToFirst()) song(it) else nothing() }
    }

    /**
     * Null while the add-on is switched off, which it knows sooner than [addOn]. Android gives an address to one app only,
     * so whoever answers is the app whose signature was looked at.
     */
    private fun ask(): Cursor? = try {
        context.contentResolver.query(Uri.parse("content://$PACKAGE"), null, null, null, null)
    } catch (_: SecurityException) {
        null
    }

    private fun nothing(): JsonObject {
        keep(null)
        return buildJsonObject { put("playing", false) }
    }

    private fun song(row: Cursor) = buildJsonObject {
        fun column(name: String) = row.getColumnIndexOrThrow(name)
        fun millis(name: String) = row.getLong(column(name)).coerceAtLeast(0)
        listOf("title", "artist", "album").forEach { name -> row.getString(column(name))?.let { put(name, it) } }
        name(row.getString(column("app")))?.let { put("app", it) }
        keep(row.getBlob(column("cover")))?.let { put("cover", it) }
        val isPlaying = row.getInt(column("playing")) == 1
        put("playing", isPlaying)
        val length = millis("length")
        val position = millis("position").coerceAtMost(if (length > 0) length else Long.MAX_VALUE)
        put("passed", position / 1000)
        put("total", length / 1000)
        if (length > 0) put("left", length / 1000 - position / 1000)
        if (!isPlaying) return@buildJsonObject
        val now = System.currentTimeMillis()
        put("start", now - position)
        if (length > 0) put("end", now - position + length)
        val speed = row.getFloat(column("speed"))
        if (speed != 1f) put("speed", speed)
    }

    private fun name(app: String): String? = try {
        context.packageManager.run { getApplicationLabel(getApplicationInfo(app, 0)).toString() }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    /** Keeps this cover and no other. Its address changes with the picture, because whoever draws it remembers it by that. */
    private fun keep(cover: ByteArray?): String? = try {
        val file = cover?.let { File(folder, "${UUID.nameUUIDFromBytes(it)}.jpg") }
        folder.listFiles().orEmpty().filter { it != file }.forEach(File::delete)
        folder.mkdirs()
        // A widget may be reading it right now, so it is only ever there as a whole.
        if (file?.exists() == false) File(folder, "new").apply { writeBytes(cover) }.renameTo(file)
        file?.let { "cover:${it.name}" }
    } catch (_: IOException) {
        null
    }

    companion object {
        /** The add-on, and also the address at which it answers. */
        const val PACKAGE = "dev.tessera.music"

        fun folder(context: Context) = File(context.filesDir, "covers")

        /** Something else that calls itself the same was not signed with the key of Tessera, and counts as missing. */
        fun addOn(context: Context): AddOn = when {
            context.packageManager.checkSignatures(context.packageName, PACKAGE) != PackageManager.SIGNATURE_MATCH -> AddOn.MISSING
            PACKAGE !in NotificationManagerCompat.getEnabledListenerPackages(context) -> AddOn.OFF
            else -> AddOn.ON
        }
    }
}

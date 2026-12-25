package dev.tessera.core.share

import dev.tessera.core.isNestedTooDeep
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.Parsed
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.EOFException
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.DateTimeException
import java.time.LocalDate
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * All widgets with what was filled in and counted, for another phone. It is a zip with this as `backup.json`, and the photos
 * beside it. The keys of AI accounts are not in it, nor is what was downloaded or where a widget was on the home screen.
 */
@Serializable
class Backup(
    @SerialName("widgets") val widgets: List<SavedCopy>,
    /** The steps of each day. They belong to no widget. */
    @SerialName("steps") val steps: Map<String, Double> = emptyMap(),
    @SerialName("version") val version: Int = VERSION,
) {
    @Serializable
    private class Header(@SerialName("version") val version: Int)

    enum class Problem { NO_BACKUP, DAMAGED, TOO_NEW }

    class UnreadableException(val problem: Problem) : IOException()

    /** Stops a file that says it is small and never ends. */
    private class Limited(stream: InputStream, private var left: Long) : FilterInputStream(stream) {
        private fun count(bytes: Int) = bytes.also { left -= it.coerceAtLeast(0); if (left < 0) throw UnreadableException(Problem.DAMAGED) }
        override fun read(): Int = super.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = count(super.read(b, off, len))
    }

    /** Writes the zip. [photo] opens one of the photos, or gives null for one that is no longer there. */
    @OptIn(ExperimentalSerializationApi::class)
    fun write(out: OutputStream, photo: (name: String) -> InputStream?) = ZipOutputStream(out).use { zip ->
        zip.putNextEntry(ZipEntry(CONTENT))
        // What it writes to must stay open for the photos.
        val content = object : OutputStream() {
            var length = 0L
            override fun write(b: Int) = zip.write(b).also { length++ }
            override fun write(b: ByteArray, off: Int, len: Int) = zip.write(b, off, len).also { length += len }
        }
        format.encodeToStream(this, content)
        // Nobody could read it again.
        if (content.length > MAX_CONTENT) throw IOException("There is too much for one file")
        zip.closeEntry()
        photos().forEach { name ->
            photo(name)?.use {
                zip.putNextEntry(ZipEntry(PHOTOS + name))
                it.copyTo(zip)
                zip.closeEntry()
            }
        }
    }

    /** The names of the photos that the widgets show. */
    private fun photos(): Set<String> = widgets.flatMap { it.answers.values }.flatMap { answer -> PHOTO.findAll(answer).map { it.groupValues[1] } }.toSet()

    companion object {
        private const val VERSION = 1
        private const val CONTENT = "backup.json"
        private const val PHOTOS = "photos/"
        private const val MAX_CONTENT = 48 * 1024 * 1024L
        private const val MAX_PHOTO = 8 * 1024 * 1024L
        private const val MAX_WIDGETS = 5_000

        /** Those of a photo that somebody picked for a widget, and nothing that could lead out of the folder. */
        private val PHOTO = Regex(""""photo:([A-Za-z0-9-]{1,64}\.jpg)"""")

        @OptIn(ExperimentalSerializationApi::class)
        private val format = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun name(day: LocalDate) = "tessera-backup-$day.zip"

        /**
         * Reads a file and hands its photos to [keep] one by one. Only those that a widget shows are looked for, so whatever else is in it stays there.
         * It has to be a file, because the list of what is in a zip is at its end, and a zip that was cut off has none.
         */
        fun read(file: File, keep: (name: String, photo: ByteArray) -> Unit): Backup {
            if (!file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }) throw UnreadableException(Problem.NO_BACKUP)
            try {
                ZipFile(file).use { zip ->
                    val content = zip.getEntry(CONTENT) ?: throw UnreadableException(Problem.NO_BACKUP)
                    // Read by itself, because nothing else is certain about a newer one.
                    if (zip.read<Header>(content).version > VERSION) throw UnreadableException(Problem.TOO_NEW)
                    val backup = zip.read<Backup>(content)
                    if (backup.widgets.size > MAX_WIDGETS) throw UnreadableException(Problem.DAMAGED)
                    backup.photos().forEach { name -> zip.getEntry(PHOTOS + name)?.let { keep(name, zip.photo(it)) } }
                    return backup
                }
            } catch (_: ZipException) {
                throw UnreadableException(Problem.DAMAGED)
            } catch (_: EOFException) {
                throw UnreadableException(Problem.DAMAGED)
            } catch (_: SerializationException) {
                throw UnreadableException(Problem.DAMAGED)
            }
        }

        @OptIn(ExperimentalSerializationApi::class)
        private inline fun <reified T> ZipFile.read(entry: ZipEntry): T = Limited(getInputStream(entry), MAX_CONTENT).use { format.decodeFromStream<T>(it) }

        /** The zip knows what each file adds up to, but reading it that way does not compare. */
        private fun ZipFile.photo(entry: ZipEntry): ByteArray {
            val bytes = Limited(getInputStream(entry), MAX_PHOTO).use { it.readBytes() }
            if (CRC32().apply { update(bytes) }.value != entry.crc) throw UnreadableException(Problem.DAMAGED)
            return bytes
        }
    }
}

/** A widget in a [Backup]. Drawings and answers are JSON in a text, as they are in the database, and so come back exactly. */
@Serializable
class SavedCopy(
    @SerialName("id") val id: String,
    @SerialName("json") val json: String,
    @SerialName("updatedAt") val updatedAt: Long,
    /** What it looked like before, the oldest first. */
    @SerialName("versions") val versions: List<String> = emptyList(),
    /** By the name of the counter, and the first day of each period. */
    @SerialName("counts") val counts: Map<String, Map<String, Double>> = emptyMap(),
    @SerialName("answers") val answers: Map<String, String> = emptyMap(),
) {
    /** Without what the app could not work with later. Null if it cannot be drawn, because a newer version made it. */
    fun checked(): SavedCopy? {
        if (!ID.matches(id) || !canDraw(json)) return null
        return SavedCopy(
            id, json, updatedAt, versions.filter(::canDraw),
            counts.filterKeys(String::isNotBlank).mapValues { (_, periods) -> checked(periods) },
            answers.filter { (name, answer) -> name.isNotBlank() && isJson(answer) },
        )
    }

    companion object {
        private val ID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        private const val MAX_ANSWER = 200_000

        fun checked(periods: Map<String, Double>) = periods.filter { (period, count) -> count.isFinite() && isDay(period) }

        private fun canDraw(json: String) = Motion.parse(json) is Parsed.Right

        private fun isDay(text: String) = try {
            LocalDate.parse(text).toString() == text
        } catch (_: DateTimeException) {
            false
        }

        private fun isJson(text: String): Boolean = text.length <= MAX_ANSWER && !isNestedTooDeep(text) && try {
            Json.parseToJsonElement(text) != JsonNull
        } catch (_: SerializationException) {
            false
        }
    }
}

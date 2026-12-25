package dev.tessera.app.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.withTransaction
import dev.tessera.app.widget.PhonePictures
import dev.tessera.core.share.Backup
import dev.tessera.core.share.SavedCopy
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What came of a backup, in numbers of widgets. [known] were here already, and [unreadable] cannot be drawn by this version. */
data class Restored(val added: Int, val known: Int, val unreadable: Int)

/** Saves all widgets to a file, and brings them back from one. */
class Backups(private val context: Context, private val db: TesseraDatabase) {
    private val folder = PhonePictures.folder(context)

    /** Returns how many widgets are in the file. */
    suspend fun save(to: Uri): Int = withContext(Dispatchers.IO) {
        val backup = collect()
        try {
            val out = context.contentResolver.openOutputStream(to, "wt") ?: throw FileNotFoundException()
            backup.write(out) { name -> File(folder, name).takeIf(File::exists)?.inputStream() }
        } catch (e: IOException) {
            // Half a file would look as if everything was safe.
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, to) }
            throw e
        }
        backup.widgets.size
    }

    private suspend fun collect(): Backup = db.withTransaction {
        val answers = db.answers().all().groupBy({ it.id.substringBefore('/') }) { it.id.substringAfter('/') to it.body }
        Backup(
            widgets = db.widgets().all().map { saved ->
                SavedCopy(
                    saved.id, saved.json, saved.updatedAt,
                    versions = db.widgets().versions(saved.id).map { it.json },
                    counts = db.counts().of(saved.id).groupBy { it.id.substringAfter('/') }.mapValues { (_, rows) -> periods(rows) },
                    answers = answers[saved.id].orEmpty().toMap(),
                )
            },
            steps = periods(db.counts().periods(STEPS)),
        )
    }

    private fun periods(rows: List<StoredCount>) = SavedCopy.checked(rows.associate { it.period to it.count })

    /** Adds what is in the file to what is here, and changes and deletes nothing. A second time, there is nothing left to add. */
    suspend fun restore(from: Uri): Restored = withContext(Dispatchers.IO) {
        val copy = File.createTempFile("restore", ".zip", context.cacheDir)
        try {
            (context.contentResolver.openInputStream(from) ?: throw FileNotFoundException()).use { it.copyTo(copy) }
            add(Backup.read(copy, ::keep))
        } finally {
            copy.delete()
        }
    }

    private fun InputStream.copyTo(file: File) = file.outputStream().use { out ->
        val buffer = ByteArray(64 * 1024)
        var length = 0L
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            length += count
            if (length > MAX_LENGTH) throw Backup.UnreadableException(Backup.Problem.NO_BACKUP)
            out.write(buffer, 0, count)
        }
    }

    /** Puts a photo back under its old name, which is what the answers call it. */
    private fun keep(name: String, photo: ByteArray) {
        val file = File(folder, name)
        // One that no widget has shown for a while may be cleared away before its widget is back, but not if it looks new.
        if (file.exists() && file.setLastModified(System.currentTimeMillis())) return
        folder.mkdirs()
        val part = File(folder, "$name.part")
        part.writeBytes(photo)
        if (!part.renameTo(file)) throw IOException()
    }

    private suspend fun add(backup: Backup): Restored {
        val copies = backup.widgets.mapNotNull { it.checked() }
        val added = db.withTransaction {
            val answered = db.answers().all().mapTo(HashSet()) { it.id }
            val added = copies.count { copy ->
                val id = place(copy)
                val isNew = db.widgets().get(id) == null
                if (isNew) {
                    db.widgets().upsert(SavedWidget(id, motionOf(copy.json)!!.name, copy.json, copy.updatedAt))
                    copy.versions.takeLast(WidgetDao.MAX_VERSIONS).forEach { db.widgets().keep(SavedVersion(widgetId = id, json = it)) }
                }
                addCounts(db.counts().of(id), copy.counts.mapKeys { (name) -> "$id/$name" })
                db.answers().upsert(copy.answers.map { (name, body) -> StoredAnswer("$id/$name", body) }.filter { it.id !in answered })
                isNew
            }
            addCounts(db.counts().periods(STEPS), mapOf(STEPS to SavedCopy.checked(backup.steps)))
            added
        }
        return Restored(added, copies.size - added, backup.widgets.size - copies.size)
    }

    /** What was counted here since then is newer, so it stays. */
    private suspend fun addCounts(here: List<StoredCount>, counts: Map<String, Map<String, Double>>) {
        val known = here.mapTo(HashSet()) { it.id to it.period }
        db.counts().upsert(counts.flatMap { (id, periods) -> periods.map { (period, count) -> StoredCount(id, period, count) } }.filter { it.id to it.period !in known })
    }

    /** The id for a widget from a file. If the one that is here never looked like that, both are kept, and the other one gets an id that is the same every time. */
    private suspend fun place(copy: SavedCopy): String {
        val here = db.widgets().get(copy.id)
        val isKnown = here == null || here.json == copy.json || db.widgets().versions(copy.id).any { it.json == copy.json }
        return if (isKnown) copy.id else UUID.nameUUIDFromBytes("${copy.id} ${copy.json}".toByteArray()).toString()
    }

    private companion object {
        /** Hundreds of widgets full of photos are far smaller. */
        const val MAX_LENGTH = 1024 * 1024 * 1024L
    }
}

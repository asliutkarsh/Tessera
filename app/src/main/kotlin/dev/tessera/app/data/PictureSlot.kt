package dev.tessera.app.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Room for one picture that an AI is to look at. It keeps a smaller copy, which has nothing in it but what can be seen: not the
 * place where a photo was taken, for example. The copy outlives the process, because Android may stop the app while the user
 * looks for the right words, and is deleted as soon as the picture is not needed any more. [name] tells several slots apart.
 */
class PictureSlot(context: Context, private val saved: SavedStateHandle, private val name: String) {
    private val resolver = context.contentResolver
    private val shelf = PhotoShelf(context)
    private val folder = File(context.cacheDir, "pictures/$name")

    var file by mutableStateOf(saved.get<String>(name)?.let { File(folder, it) }?.takeIf { it.exists() })
        private set

    init {
        deleteOthers()
    }

    /** Returns false for something that is not a picture. */
    suspend fun put(picture: Uri): Boolean {
        val copy = withContext(Dispatchers.IO) { copy(picture) } ?: return false
        show(copy)
        return true
    }

    private fun copy(picture: Uri): File? = try {
        // Another app may have sent it, and must not get at the files of this one that way.
        if (picture.scheme != ContentResolver.SCHEME_CONTENT) null else shelf.read(picture, LARGEST)?.let { bitmap ->
            folder.mkdirs()
            File(folder, "${UUID.randomUUID()}.jpg").also { file -> file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) } }
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        // Whatever goes wrong in the app that has the picture arrives here.
        null
    }

    suspend fun bytes(): ByteArray? = file?.let { file ->
        withContext(Dispatchers.IO) {
            try {
                file.readBytes()
            } catch (_: IOException) {
                null
            }
        }
    }

    fun clear() = show(null)

    private fun show(file: File?) {
        this.file = file
        saved[name] = file?.name
        deleteOthers()
    }

    private fun deleteOthers() = folder.listFiles().orEmpty().filter { it != file }.forEach(File::delete)

    private companion object {
        /** In pixels, of the longer side. Models shrink what is much larger. */
        const val LARGEST = 1536f
        const val QUALITY = 88
    }
}

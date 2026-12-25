package dev.tessera.app.ui.settings

import android.content.ActivityNotFoundException
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.tessera.app.data.Backups
import dev.tessera.app.data.Restored
import dev.tessera.app.graph
import dev.tessera.app.ui.Hint
import dev.tessera.app.ui.Notice
import dev.tessera.app.ui.NoticeText
import dev.tessera.app.ui.PageRow
import dev.tessera.app.ui.SectionTitle
import dev.tessera.app.ui.app
import dev.tessera.core.share.Backup
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.launch

/** Saves and restores, also when the screen is turned meanwhile. */
class BackupModel(private val backups: Backups) : ViewModel() {
    /** What is going on now, in words. */
    var work by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<Notice?>(null)
        private set

    fun save(to: Uri) = run("Saving", "The file could not be saved. Pick another place and try again.") {
        val count = backups.save(to)
        if (count == 0) "Saved, but there are no widgets of yours in it yet." else "Saved, with ${widgets(count)} in it. Keep the file somewhere other than on this phone."
    }

    fun restore(from: Uri) = run("Restoring", "The file could not be read. Try again, or save it on your phone first.") { report(backups.restore(from)) }

    private fun report(result: Restored) = listOfNotNull(
        when {
            result.added == 1 -> "1 widget is back. Open it to put it on your home screen again."
            result.added > 0 -> "${result.added} widgets are back. Open them to put them on your home screen again."
            result.known > 0 -> "All of them are here already."
            result.unreadable == 0 -> "There are no widgets in this file."
            else -> null
        },
        if (result.added > 0 && result.known > 0) "${widgets(result.known)} ${if (result.known == 1) "was" else "were"} here already." else null,
        if (result.unreadable > 0) "${widgets(result.unreadable)} ${if (result.unreadable == 1) "needs" else "need"} a newer version of Tessera. Update the app and restore the file again." else null,
    ).joinToString(" ")

    private fun widgets(count: Int) = if (count == 1) "1 widget" else "$count widgets"

    private fun run(what: String, failure: String, action: suspend () -> String) {
        if (work != null) return
        work = what
        notice = null
        viewModelScope.launch {
            notice = try {
                Notice(action())
            } catch (e: Backup.UnreadableException) {
                Notice(
                    when (e.problem) {
                        Backup.Problem.NO_BACKUP -> "This file is not a backup of Tessera. The name of one begins with tessera-backup."
                        Backup.Problem.DAMAGED -> "This backup is damaged or not complete, so nothing was restored. Copy the file again and try once more."
                        Backup.Problem.TOO_NEW -> "This backup comes from a newer version of Tessera. Update the app and try again."
                    },
                    isError = true,
                )
            } catch (_: IOException) {
                Notice(failure, isError = true)
            } catch (_: SecurityException) {
                Notice(failure, isError = true)
            } finally {
                work = null
            }
        }
    }
}

/** What goes into files and comes out of them. Android's own picker opens for each, so this needs no permission. */
@Composable
internal fun FilesSection(onWidget: (Uri) -> Unit, model: BackupModel = viewModel { BackupModel(app.graph.backups) }) {
    val context = LocalContext.current
    var isExplaining by rememberSaveable { mutableStateOf(false) }
    val saver = rememberLauncherForActivityResult(CreateDocument("application/zip")) { it?.let(model::save) }
    val restorer = rememberLauncherForActivityResult(OpenDocument()) { it?.let(model::restore) }
    val opener = rememberLauncherForActivityResult(OpenDocument()) { it?.let(onWidget) }
    fun pick(launch: () -> Unit) = try {
        launch()
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "There is no app for files on this phone", Toast.LENGTH_LONG).show()
    }

    SectionTitle("Your widgets")
    Hint("They are only on this phone. Save them to a file in case you lose or change it.")
    Column {
        PageRow("Save all widgets to a file", "With what you filled in and counted") { isExplaining = true }
        // Files change their type on the way through other apps, so any can be picked.
        PageRow("Restore from a file", "Adds what is in it, and changes nothing that is here") { pick { restorer.launch(arrayOf("*/*")) } }
        PageRow("Open a widget from a file", "One that somebody sent you") { pick { opener.launch(arrayOf("*/*")) } }
    }
    model.work?.let { Hint(it) }
    model.notice?.let { NoticeText(it) }
    if (isExplaining) AlertDialog(
        onDismissRequest = { isExplaining = false },
        title = { Text("Save all widgets?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The file has everything you filled in, such as notes, photos, and the names and numbers of people. It is not encrypted, so keep it where only you can open it.")
                Text("Keys of AI accounts are not in it.")
            }
        },
        confirmButton = { TextButton(onClick = { isExplaining = false; pick { saver.launch(Backup.name(LocalDate.now())) } }) { Text("Choose a place") } },
        dismissButton = { TextButton(onClick = { isExplaining = false }) { Text("Cancel") } },
    )
}

package dev.tessera.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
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

/** How to get a widget onto the lock screen. An app cannot put it there itself. */
@Composable
fun LockScreenSteps() {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    TextButton(onClick = { isOpen = true }) { Text("Show it on the lock screen too") }
    if (isOpen) AlertDialog(
        onDismissRequest = { isOpen = false },
        title = { Text("On the lock screen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. Open the lock screen settings of your phone and turn on “Widgets on lock screen”.")
                Text("2. Lock your phone, wake it up, and swipe left.")
                Text("3. Touch and hold to add a widget from Tessera. Then tap it and choose this one.")
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    isOpen = false
                    try {
                        context.startActivity(Intent("android.settings.LOCK_SCREEN_SETTINGS"))
                    } catch (_: ActivityNotFoundException) {
                        context.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
                    }
                },
            ) { Text("Open settings") }
        },
        dismissButton = { TextButton(onClick = { isOpen = false }) { Text("Close") } },
    )
}

/** [seen] is what the widget shows about somebody. */
@Composable
fun LockScreenNotice(seen: List<String>, onPlace: () -> Unit, onCancel: () -> Unit) = AlertDialog(
    onDismissRequest = onCancel,
    title = { Text("Show this on the lock screen?") },
    text = { Text("Anybody who picks up your phone can see ${list(seen)} there, also while it is locked.") },
    confirmButton = { TextButton(onClick = onPlace) { Text("Show it") } },
    dismissButton = { TextButton(onClick = onCancel) { Text("Choose another") } },
)

private fun list(words: List<String>) = if (words.size < 2) words.joinToString() else words.dropLast(1).joinToString(", ") + " and " + words.last()

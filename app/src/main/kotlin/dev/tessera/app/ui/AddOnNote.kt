package dev.tessera.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.tessera.app.data.AddOn
import dev.tessera.app.data.MusicReader

/** What to do before a widget can show the real song. There is no permission to ask for, because another app has it. */
@Composable
fun AddOnNote(addOn: AddOn) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (addOn == AddOn.MISSING) {
            Hint("The song is an example. To show what is really playing, get the add-on Tessera Now Playing.")
            Hint("It is an app of its own because Android only tells this to apps with access to your notifications, and Tessera does not want that. In some countries Android refuses such an app when it comes from a browser. There it can only be installed from a computer.")
            OutlinedButton(onClick = { context.openPage("https://github.com/asliutkarsh/Tessera/releases/latest") }) { Text("Get the add-on") }
        } else {
            Hint("The song is an example until you switch on Tessera Now Playing.")
            OutlinedButton(onClick = { context.packageManager.getLaunchIntentForPackage(MusicReader.PACKAGE)?.let(context::startActivity) }) { Text("Open the add-on") }
        }
    }
}

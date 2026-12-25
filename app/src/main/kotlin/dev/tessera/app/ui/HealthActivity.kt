package dev.tessera.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.tessera.app.R
import dev.tessera.app.data.HealthAccess

/** Says what happens to what Tessera reads from Health Connect, which opens it from its own dialog and from its settings. */
class HealthActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TesseraTheme {
                HealthPage(onBack = ::finish, onOpen = if (HealthAccess.isPossible(this)) ({ HealthAccess.openSettings(this) }) else null)
            }
        }
    }
}

@Composable
private fun HealthPage(onBack: () -> Unit, onOpen: (() -> Unit)?) = ScrollingPage(stringResource(R.string.health_label), onBack) {
    Text("Your watch or its app writes how you slept, your pulse and your sport into Health Connect. A widget can show it.")
    SectionTitle("What Tessera reads")
    Text("Only what one of your widgets shows, and only if you allow it:")
    Text("Sleep: when you slept, and how deeply")
    Text("Pulse: your heart rate, also at rest")
    Text("Sport: your workouts, with distance and calories")
    Text("With one more permission it reads them in the background too, so that the widget keeps up while the app is closed. Tessera never changes or adds anything.")
    SectionTitle("Where it stays")
    Text("On this phone. Tessera uses it to draw your widgets and for nothing else. It never goes to an AI or to anybody else, and it is not in a widget that you share.")
    SectionTitle("How to take it back")
    Text("Open Health Connect, choose Tessera, and turn off what it should no longer read. That part of the widget then becomes empty.")
    if (onOpen != null) Button(onOpen, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = CircleShape) { Text("Open Health Connect") }
}

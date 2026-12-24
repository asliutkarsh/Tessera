package dev.tessera.app.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import dev.tessera.app.ui.Hint
import dev.tessera.app.ui.LinkButton
import dev.tessera.app.ui.PageRow
import dev.tessera.app.ui.ScrollingPage
import dev.tessera.app.ui.openPage

private class Library(val name: String, val owner: String, val url: String)

private val LIBRARIES = listOf(
    Library("Kotlin, coroutines and serialization", "JetBrains", "https://github.com/JetBrains/kotlin"),
    Library("Jetpack Compose, Glance, Room, WorkManager, Activity and Lifecycle", "The Android Open Source Project", "https://github.com/androidx/androidx"),
    Library("OkHttp and Okio", "Square", "https://github.com/square/okhttp"),
    Library("ZXing", "The ZXing authors", "https://github.com/zxing/zxing"),
    Library("ZXing Android Embedded", "JourneyApps", "https://github.com/journeyapps/zxing-android-embedded"),
)

@Composable
fun LicencesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    ScrollingPage("Open-source licences", onBack) {
        Hint("Tessera is built with these libraries. All of them are under the Apache License 2.0.")
        LinkButton("Read the licence", "https://www.apache.org/licenses/LICENSE-2.0")
        LIBRARIES.forEach { library ->
            PageRow(library.name, library.owner) { context.openPage(library.url) }
        }
    }
}

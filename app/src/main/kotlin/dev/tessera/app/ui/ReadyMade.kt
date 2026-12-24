package dev.tessera.app.ui

import android.content.Context

/** Widgets that come with the app, to use as they are or to change. */
object ReadyMade {
    /** In the order in which they are shown. Two small ones go next to each other. */
    val NAMES = listOf(
        "cat", "mumbai", "fish", "plant", "bali", "bitcoin", "water", "breathe", "hiker", "weather", "meeting", "scoreboard", "night-clock", "launch",
    )

    fun load(context: Context): Map<String, String> =
        NAMES.associateWith { name -> context.assets.open("motions/$name.json").bufferedReader().use { it.readText() } }
}

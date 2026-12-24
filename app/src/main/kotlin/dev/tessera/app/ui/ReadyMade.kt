package dev.tessera.app.ui

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.FileNotFoundException

/** A widget that comes with the app, to use as it is or to change. [words] are what people may look for. */
class ReadyMade(val id: String, val name: String, val theme: String, val width: Int, val height: Int, words: List<String>) {
    private val words = (name.split(' ', '-') + theme + words).map { it.lowercase() }

    /** Whether each word of the [search] is the beginning of one that belongs to this widget. */
    fun matches(search: String) = search.lowercase().split(' ', ',').all { part -> words.any { it.startsWith(part) } }
}

/** All widgets that come with the app. There are hundreds, so only a list of them is read until they are shown. */
class Gallery(context: Context) {
    private val assets = context.applicationContext.assets

    /** In the order in which they are shown. */
    val all: List<ReadyMade> by lazy {
        Json.parseToJsonElement(read("gallery.json")).jsonArray.map { entry ->
            fun text(key: String) = entry.jsonObject.getValue(key).jsonPrimitive
            ReadyMade(
                text("id").content, text("name").content, text("theme").content, text("width").int, text("height").int,
                entry.jsonObject.getValue("words").jsonArray.map { it.jsonPrimitive.content },
            )
        }
    }

    /** The drawing, or null if a newer version of the app no longer has it. */
    fun json(id: String): String? = try {
        read("motions/$id.json")
    } catch (_: FileNotFoundException) {
        null
    }

    private fun read(path: String) = assets.open(path).bufferedReader().use { it.readText() }
}

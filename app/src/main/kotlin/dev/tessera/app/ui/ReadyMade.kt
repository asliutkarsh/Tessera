package dev.tessera.app.ui

import android.content.Context
import dev.tessera.app.widget.HomeWidgets
import java.io.FileNotFoundException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A widget that comes with the app, to use as it is or to change. [words] are what people may look for, and the first of its [themes] suits it best. */
class ReadyMade(val id: String, val name: String, val themes: List<String>, val width: Int, val height: Int, words: List<String>) {
    val isStack get() = STACKS in themes

    private val words = (name.split(' ', '-') + themes + words).map { it.lowercase() }

    /** Whether each word of the [search] is the beginning of one that belongs to this widget. */
    fun matches(search: String) = search.lowercase().split(' ', ',').all { part -> words.any { it.startsWith(part) } }

    /** The same for its name alone. */
    fun isCalled(search: String) = search.isEmpty() || name.lowercase().startsWith(search.lowercase())

    private companion object {
        const val STACKS = "Stacks"
    }
}

/** All widgets that come with the app. There are hundreds, so only a list of them is read until they are shown. */
class Gallery(context: Context) {
    private val assets = context.applicationContext.assets
    private val list by lazy { Json.parseToJsonElement(read("gallery.json")).jsonObject }

    /** What the widgets are sorted by, in the order in which that is shown. */
    val themes: List<String> by lazy { list.getValue("themes").jsonArray.map { it.jsonPrimitive.content } }

    /** In the order in which they are shown. */
    val all: List<ReadyMade> by lazy {
        // A compass or a level is no use without the player, which is what listens to the sensors.
        list.getValue("widgets").jsonArray.filter { HomeWidgets.canPlay || "live" !in it.jsonObject }.map { entry ->
            fun text(key: String) = entry.jsonObject.getValue(key).jsonPrimitive
            fun texts(key: String) = entry.jsonObject[key]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
            ReadyMade(text("id").content, text("name").content, listOf(text("theme").content) + texts("more"), text("width").int, text("height").int, texts("words"))
        }
    }

    /** The drawing, or null if a newer version of the app no longer has it. */
    fun json(id: String): String? = try {
        val json = read("motions/$id.json")
        if (STACK !in json.take(STACK_BY)) json else {
            // A stack names other widgets that come with the app.
            val stack = Json.parseToJsonElement(json).jsonObject
            val cards = stack.getValue("stack").jsonArray.map { Json.parseToJsonElement(read("motions/${it.jsonPrimitive.content}.json")) }
            JsonObject(stack + ("stack" to JsonArray(cards))).toString()
        }
    } catch (_: FileNotFoundException) {
        null
    }

    private fun read(path: String) = assets.open(path).bufferedReader().use { it.readText() }

    private companion object {
        const val STACK = "\"stack\""

        /** It comes right after the name. */
        const val STACK_BY = 100
    }
}

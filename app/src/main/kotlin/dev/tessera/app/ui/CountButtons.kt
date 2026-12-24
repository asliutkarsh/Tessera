package dev.tessera.app.ui

import dev.tessera.core.TAP_ADD_PREFIX
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

@OptIn(ExperimentalSerializationApi::class)
private val Pretty = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

/**
 * Lets the user count from the home screen, by giving a metric card a button to add one and one to take it back.
 * Like `TemplateEdits`, it works on the JSON tree, so the rest of what the author wrote stays as it was.
 */
fun withCountButtons(json: String, card: Int, counter: String): String {
    val root = Pretty.parseToJsonElement(json).jsonObject
    fun button(label: String, tap: String) = buildJsonObject {
        put("label", label)
        put("tap", tap)
    }
    val buttons = JsonArray(listOf(button("−1", "$TAP_ADD_PREFIX$counter:-1"), button("+1", TAP_ADD_PREFIX + counter)))
    val layout = root.getValue("layout").jsonObject
    val cards = layout["cards"] as? JsonArray
    val edited = if (cards == null) layout + ("buttons" to buttons) else layout + (
        "cards" to JsonArray(cards.mapIndexed { i, old -> if (i == card) JsonObject(old.jsonObject + ("buttons" to buttons)) else old })
    )
    return Pretty.encodeToString(JsonElement.serializer(), JsonObject(root + ("layout" to JsonObject(edited))))
}

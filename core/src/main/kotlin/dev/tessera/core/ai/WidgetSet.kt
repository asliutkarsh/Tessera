package dev.tessera.core.ai

import dev.tessera.core.CalendarSource
import dev.tessera.core.CounterSource
import dev.tessera.core.DeviceSource
import dev.tessera.core.ListSource
import dev.tessera.core.PhotosSource
import dev.tessera.core.Source
import dev.tessera.core.StepsSource
import dev.tessera.core.TextSource
import dev.tessera.core.WeatherSource
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * What a widget of a set can show, with the size that suits it, in the order in which they are drawn. The first one is what the others
 * are measured by. [brief] tells the AI about it, and [reads] is how its data gives it away. What only shows the time has none.
 */
@Serializable
enum class Part(val title: String, val width: Int, val height: Int, internal val brief: String, internal val reads: ((Source) -> Boolean)? = null) {
    @SerialName("clock") CLOCK(
        "Clock", 360, 170,
        "the time. It is the largest thing in the whole set: big numbers, or a dial with hands, whichever suits the style, with the day small beside it. It needs no data. A tap does \"open:alarms\"",
    ),
    @SerialName("weather") WEATHER(
        "Weather", 170, 170,
        "the weather, from the source WEATHER_SOURCE. The temperature now is the main number. What the sky does is drawn as a small scene in this style, for each of its kinds, by day and by night. Today's highest and lowest are small. " +
            "Only something wider or taller than a square also has the next days. A tap does \"refresh\"",
        { it is WeatherSource },
    ),
    @SerialName("battery") BATTERY(
        "Battery", 170, 170,
        "how full the battery is, from the source { \"type\": \"device\" }. The level is the main number, and something in the picture fills, grows or wakes up with it. While it charges, that can be seen. A tap does \"open:battery\"",
        { it is DeviceSource },
    ),
    @SerialName("calendar") CALENDAR(
        "Calendar", 360, 170,
        "what comes next, from the source { \"type\": \"calendar\", \"days\": 2 }: its title, when it starts, and how long it still is until then. If there is room, the one after it is there too, smaller. " +
            "With nothing planned it says so in a friendly way. A tap does \"open:calendar\"",
        { it is CalendarSource },
    ),
    @SerialName("steps") STEPS(
        "Steps", 170, 170,
        "the steps of today, from the source { \"type\": \"steps\", \"goal\": 8000 }. The number is the main thing, and something in the picture gets on with it until the goal is reached",
        { it is StepsSource },
    ),
    @SerialName("date") DATE(
        "Date", 170, 170,
        "the date of today. The number of the day is the main thing, and the weekday and the month are small. It needs no data. A tap does \"open:calendar\"",
    ),
    @SerialName("notes") NOTES(
        "Note", 360, 170,
        "a note that the person writes, from the source { \"type\": \"text\", \"label\": \"Your note\", \"sample\": a short friendly example }. The text has room to wrap, and says how to begin while it is empty. A tap does \"edit:\" and the name of the source",
        { it is TextSource || it is ListSource },
    ),
    @SerialName("water") WATER(
        "Water", 170, 170,
        "glasses of water, from the source { \"type\": \"counter\", \"goal\": 8, \"resets\": \"daily\" }. Something in the picture fills up with every glass. A tap adds one, and a small area takes one back",
        { it is CounterSource },
    ),
    @SerialName("photos") PHOTOS(
        "Photo", 170, 170,
        "a photo that the person picks, from the source { \"type\": \"photos\", \"label\": \"Photo\", \"count\": 1 }. It is as large as it can be, in a shape or a frame of this style, and there is something to look at while there is none. " +
            "A tap does \"edit:\" and the name of the source",
        { it is PhotosSource },
    ),
}

/** One widget of a set. [id] is where it is saved once it is finished, and [edition] the style sheet it was drawn after. */
@Serializable
data class Member(
    @SerialName("part") val part: Part,
    @SerialName("width") val width: Int = part.width,
    @SerialName("height") val height: Int = part.height,
    @SerialName("id") val id: String? = null,
    @SerialName("edition") val edition: Int = 0,
)

/**
 * Widgets that belong together, from the first word to the finished drawings. [request] is their style in the words of the person, and
 * [changes] what was said about it later. [style] is the sheet that follows from that, and null as long as nothing has been drawn. Each
 * new sheet is another [edition].
 */
@Serializable
data class WidgetSet(
    @SerialName("request") val request: String = "",
    @SerialName("changes") val changes: List<String> = emptyList(),
    /** Whose weather is shown. */
    @SerialName("place") val place: String = "",
    @SerialName("members") val members: List<Member> = listOf(Part.CLOCK, Part.WEATHER, Part.BATTERY, Part.CALENDAR).map(::Member),
    @SerialName("style") val style: String? = null,
    @SerialName("edition") val edition: Int = 0,
) {
    /** What is still to be drawn, or to be drawn again. */
    val missing: List<Member> get() = members.filter { !isDone(it) }

    fun isDone(member: Member) = member.id != null && member.edition == edition

    /** What the style is called. */
    val name: String? get() = style?.let(::parseOrNull).at("name").string?.trim()?.take(40)?.ifEmpty { null }

    val hasWeather: Boolean get() = members.any { it.part == Part.WEATHER }

    fun with(member: Member) = copy(members = members.map { if (it.part == member.part) member else it })

    fun encode(): String = JSON.encodeToString(serializer(), this)

    companion object {
        const val MAX_MEMBERS = 6
        private val JSON = Json { ignoreUnknownKeys = true }

        fun decode(text: String): WidgetSet? = try {
            JSON.decodeFromString(serializer(), text)
        } catch (_: SerializationException) {
            null
        }
    }
}

package dev.tessera.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** The document a user writes, pastes or imports. Everything a widget shows is derived from it. */
@Serializable
data class WidgetTemplate(
    val schema: Int = SCHEMA_VERSION,
    val name: String,
    val description: String? = null,
    val theme: Theme = Theme(),
    val sources: Map<String, Source> = emptyMap(),
    val alerts: List<Alert> = emptyList(),
    val layout: Layout,
) {
    /** The cards to show, in order. A plain layout is a deck of one. */
    val cards: List<Card>
        get() = when (layout) {
            is DeckLayout -> layout.cards
            is Card -> listOf(layout)
        }

    companion object {
        const val SCHEMA_VERSION = 1
    }
}

@Serializable
data class Theme(
    val mode: ThemeMode = ThemeMode.DARK,
    /** `#RRGGBB`, or [DYNAMIC_ACCENT] for the Material You colour of the device. */
    val accent: String = DYNAMIC_ACCENT,
    val font: FontChoice = FontChoice.SANS,
    val weight: WeightChoice = WeightChoice.MEDIUM,
    val radius: Int = 24,
    val padding: Int = 16,
) {
    companion object {
        const val DYNAMIC_ACCENT = "dynamic"
    }
}

@Serializable
enum class ThemeMode {
    @SerialName("dark") DARK,
    @SerialName("light") LIGHT,
    @SerialName("oled") OLED,
    @SerialName("system") SYSTEM,
}

/** RemoteViews can only use fonts already on the device, so these are families rather than files. */
@Serializable
enum class FontChoice {
    @SerialName("sans") SANS,
    @SerialName("mono") MONO,
    @SerialName("serif") SERIF,
}

@Serializable
enum class WeightChoice {
    @SerialName("normal") NORMAL,
    @SerialName("medium") MEDIUM,
    @SerialName("bold") BOLD,
}

@Serializable
sealed interface Source

/** A source that is downloaded and cached. */
@Serializable
sealed interface NetworkSource : Source {
    val refreshMinutes: Int
}

@Serializable
@SerialName("static")
data class StaticSource(val data: JsonElement) : Source

@Serializable
@SerialName("rest")
data class RestSource(
    val url: String,
    /** May hold `{{ secret.name }}`, as may [url]. The key itself lives in the vault. */
    val headers: Map<String, String> = emptyMap(),
    override val refreshMinutes: Int = 30,
    /** What a response looks like. Shown in previews only, never on a placed widget. */
    val sample: JsonElement? = null,
) : NetworkSource

/** An RSS or Atom feed, read as `{ title, link, items: [{ title, link, date, summary, author }] }`. */
@Serializable
@SerialName("feed")
data class FeedSource(
    val url: String,
    override val refreshMinutes: Int = 60,
) : NetworkSource

/** Open-Meteo, which needs no key. See [Weather] for the shape of the data. */
@Serializable
@SerialName("weather")
data class WeatherSource(
    val place: String,
    val units: Units = Units.METRIC,
    override val refreshMinutes: Int = 60,
) : NetworkSource

@Serializable
enum class Units {
    @SerialName("metric") METRIC,
    @SerialName("imperial") IMPERIAL,
}

/**
 * A number the user changes by tapping, read as `{ value, goal, streak, best, history }`.
 * Widgets that use the same [id] share one count, and it survives editing the template.
 */
@Serializable
@SerialName("counter")
data class CounterSource(
    val id: String,
    val goal: Double? = null,
    val resets: CounterReset = CounterReset.DAILY,
) : Source

@Serializable
enum class CounterReset {
    @SerialName("daily") DAILY,
    @SerialName("weekly") WEEKLY,
    @SerialName("monthly") MONTHLY,
    @SerialName("never") NEVER,
}

/** Steps walked today, from the phone's own sensor. Has the same shape as a daily counter. */
@Serializable
@SerialName("steps")
data class StepsSource(val goal: Double = 8000.0) : Source

/** Upcoming events, read as `{ next, events: [{ title, start, end, allDay, location, calendar }] }`. */
@Serializable
@SerialName("calendar")
data class CalendarSource(val days: Int = 2) : Source

/** Battery and next alarm, read on the device when the widget refreshes. */
@Serializable
@SerialName("device")
data object DeviceSource : Source

@Serializable
sealed interface Layout

/** A layout that fits in one widget face, and so can also be one page of a deck. */
@Serializable
sealed interface Card : Layout {
    /** `refresh`, `none`, an `https://` link, `add:source`, `add:source:amount` or `reset:source`. */
    val tap: String
    val colors: CardColors?
}

/**
 * Each is text that resolves to a [WidgetColor], such as `{{ $gold.price < 90000 ? 'red' : '' }}`.
 * Blank or missing leaves the theme's own colour.
 */
@Serializable
data class CardColors(
    val value: String? = null,
    val accent: String? = null,
    val background: String? = null,
)

@Serializable
data class CardButton(
    val label: String,
    /** The same values as a card's `tap`. */
    val tap: String,
)

/** Exactly one of [values] and [track] is set. */
@Serializable
data class Chart(
    /** An expression that selects an array of numbers, such as `$coin.prices[*][1]`. */
    val values: String? = null,
    /** An expression for one number, which the app writes down at every refresh to build up a line. */
    val track: String? = null,
    /** How far back a tracked line goes. */
    val days: Int = 7,
    val kind: ChartKind = ChartKind.LINE,
)

@Serializable
enum class ChartKind {
    @SerialName("line") LINE,
    @SerialName("bars") BARS,
}

/** Notifies when [condition] becomes true, and not again until it has been false. */
@Serializable
data class Alert(
    @SerialName("when") val condition: String,
    val message: String,
    val title: String? = null,
    /** The shortest time between two notifications, for a value that hovers around its limit. */
    val everyMinutes: Int = 60,
)

@Serializable
@SerialName("metric")
data class MetricCard(
    val label: String,
    val value: String,
    val delta: String? = null,
    val caption: String? = null,
    val progress: Progress? = null,
    val chart: Chart? = null,
    val buttons: List<CardButton> = emptyList(),
    override val tap: String = TAP_REFRESH,
    override val colors: CardColors? = null,
) : Card

@Serializable
data class Progress(val value: String, val max: String = "100")

@Serializable
@SerialName("list")
data class ListCard(
    val title: String,
    /** A single binding that selects the array to repeat over, such as `$todos.items`. */
    val items: String,
    val row: RowTemplate,
    val limit: Int = 5,
    val empty: String = "Nothing here",
    override val tap: String = TAP_REFRESH,
    override val colors: CardColors? = null,
) : Card

/** Bindings in here may use `@` for the current item. */
@Serializable
data class RowTemplate(
    val title: String,
    val subtitle: String? = null,
    val trailing: String? = null,
    val tap: String? = null,
    /** The colour of [trailing]. Text that resolves to a [WidgetColor]. */
    val color: String? = null,
)

@Serializable
@SerialName("photo")
data class PhotoCard(
    /** An `https://` image, or `local:<id>` for one picked on this device. */
    val image: String,
    val title: String? = null,
    val text: String? = null,
    override val tap: String = TAP_REFRESH,
    override val colors: CardColors? = null,
) : Card

@Serializable
@SerialName("text")
data class TextCard(
    val text: String,
    val title: String? = null,
    override val tap: String = TAP_REFRESH,
    override val colors: CardColors? = null,
) : Card

@Serializable
@SerialName("deck")
data class DeckLayout(
    val cards: List<Card>,
    /** 0 leaves rotation to the arrows. */
    val rotateMinutes: Int = 0,
) : Layout

const val TAP_REFRESH = "refresh"
const val TAP_NONE = "none"
const val TAP_ADD_PREFIX = "add:"
const val TAP_RESET_PREFIX = "reset:"
const val LOCAL_IMAGE_PREFIX = "local:"

/** WorkManager will not run periodic work more often than this. */
const val MIN_REFRESH_MINUTES = 15

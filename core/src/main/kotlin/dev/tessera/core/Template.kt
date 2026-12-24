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

@Serializable
@SerialName("static")
data class StaticSource(val data: JsonElement) : Source

@Serializable
@SerialName("rest")
data class RestSource(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val refreshMinutes: Int = 30,
    /** What a response looks like. Shown in previews only, never on a placed widget. */
    val sample: JsonElement? = null,
) : Source

/** Battery and next alarm, read on the device when the widget refreshes. */
@Serializable
@SerialName("device")
data object DeviceSource : Source

@Serializable
sealed interface Layout

/** A layout that fits in one widget face, and so can also be one page of a deck. */
@Serializable
sealed interface Card : Layout {
    /** `refresh`, `none`, or an `https://` link. */
    val tap: String
}

@Serializable
@SerialName("metric")
data class MetricCard(
    val label: String,
    val value: String,
    val delta: String? = null,
    val caption: String? = null,
    val progress: Progress? = null,
    override val tap: String = TAP_REFRESH,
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
) : Card

/** Bindings in here may use `@` for the current item. */
@Serializable
data class RowTemplate(
    val title: String,
    val subtitle: String? = null,
    val trailing: String? = null,
    val tap: String? = null,
)

@Serializable
@SerialName("photo")
data class PhotoCard(
    /** An `https://` image, or `local:<id>` for one picked on this device. */
    val image: String,
    val title: String? = null,
    val text: String? = null,
    override val tap: String = TAP_REFRESH,
) : Card

@Serializable
@SerialName("text")
data class TextCard(
    val text: String,
    val title: String? = null,
    override val tap: String = TAP_REFRESH,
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
const val LOCAL_IMAGE_PREFIX = "local:"

/** WorkManager will not run periodic work more often than this. */
const val MIN_REFRESH_MINUTES = 15

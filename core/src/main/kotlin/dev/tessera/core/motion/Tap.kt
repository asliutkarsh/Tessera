package dev.tessera.core.motion

import dev.tessera.core.Own
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What happens when part of the widget is tapped. */
@Serializable
sealed interface Tap {
    /** Something that Android has to open. Nothing else can happen at the same tap. */
    @Serializable
    sealed interface Opens : Tap

    @Serializable
    data class Add(val counter: String, val amount: Double) : Tap
    @Serializable
    data class Set(val counter: String, val value: Double) : Tap

    /** A whole number from 1 to [sides], by chance. */
    @Serializable
    data class Roll(val counter: String, val sides: Int) : Tap
    @Serializable
    data class Reset(val counter: String) : Tap
    @Serializable
    data class Tick(val list: String, val index: Int) : Tap
    @Serializable
    data class Timer(val timer: String, val change: Own.TimerChange) : Tap
    @Serializable
    data class Switch(val control: Control) : Tap
    @Serializable
    data object Refresh : Tap

    @Serializable
    data class Open(val url: String) : Opens

    /** Lets the person say what the widget asks for. */
    @Serializable
    data class Edit(val source: String) : Opens
    @Serializable
    data class App(val source: String, val index: Int) : Opens
    @Serializable
    data class Call(val source: String, val index: Int) : Opens
    @Serializable
    data class Message(val source: String, val index: Int) : Opens

    /** Something that every phone has. [number] is for a timer, in minutes. */
    @Serializable
    data class Go(val place: Place, val number: Int? = null) : Opens
}

/** Things of the phone that can be opened without knowing which app does it, and without a permission. */
@Serializable
enum class Place {
    CAMERA, VIDEO, GALLERY, PHONE, CONTACTS, MESSAGES, MAIL, BROWSER, SEARCH, VOICE, CALENDAR, ALARMS, TIMER, MAPS, MUSIC, CALCULATOR, STORE, WEATHER, FITNESS,
    SETTINGS, WIFI, INTERNET, BLUETOOTH, NFC, LOCATION, AIRPLANE, SOUND, VOLUME, DISPLAY, BATTERY, STORAGE, NOTIFICATIONS, APPS,
}

/** Things of the phone that can be changed from a widget, without a permission. [words] is how they are written. */
@Serializable
enum class Control(val words: String) {
    TORCH("torch"),
    RINGER("ringer"), RING("ringer:ring"), VIBRATE("ringer:vibrate"),
    LOUDER("volume:up"), QUIETER("volume:down"), MUTE("volume:mute"),
    PLAY("media:play"), NEXT("media:next"), PREVIOUS("media:previous"),
}

/** The edges are fractions of the width and height of the widget. [taps] happen one after the other. */
data class TapArea(val left: Float, val top: Float, val right: Float, val bottom: Float, val taps: List<Tap>, val label: String) {
    /** Whether the person may want something else to happen here: it is the whole widget, and nothing in it depends on the tap. */
    val isUpToYou: Boolean
        get() = left <= 0 && top <= 0 && right >= 1 && bottom >= 1 && taps.all { it is Tap.Go || it is Tap.Open || it is Tap.Refresh || it is Tap.Switch }
}

/** Taps as a text, to hand them over to another part of the app. */
fun writeTaps(taps: List<Tap>): String = Json.encodeToString(taps)

/** Empty for something that [writeTaps] did not write. */
fun readTaps(text: String): List<Tap> = try {
    Json.decodeFromString(text)
} catch (_: IllegalArgumentException) {
    emptyList()
}

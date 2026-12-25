package dev.tessera.app.widget

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.widget.Toast
import dev.tessera.app.graph
import dev.tessera.app.ui.MainActivity
import dev.tessera.core.motion.Place
import dev.tessera.core.motion.Tap
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Opens what a tap asks for. False if somebody has to say first which app or person that is. */
suspend fun open(context: Context, widgetId: String, tap: Tap.Opens): Boolean {
    suspend fun answer(source: String, index: Int, key: String): String? {
        val entries = context.graph.store.answer(widgetId, source) as? JsonArray
        return ((entries?.getOrNull(index) as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull?.ifEmpty { null }
    }
    val intents = when (tap) {
        is Tap.Edit -> return false
        is Tap.Open -> listOf(Intent(Intent.ACTION_VIEW, Uri.parse(tap.url)))
        is Tap.Go -> intents(tap.place, tap.number)
        is Tap.App -> listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                .setComponent(ComponentName.unflattenFromString(answer(tap.source, tap.index, "app") ?: return false)),
        )
        is Tap.Call -> listOf(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", answer(tap.source, tap.index, "number") ?: return false, null)))
        is Tap.Message -> listOf(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", answer(tap.source, tap.index, "number") ?: return false, null)))
    }
    val opened = intents.any { intent ->
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            // Some phones keep a part of their settings to themselves.
            false
        }
    }
    if (!opened) Toast.makeText(context, if (tap is Tap.App) "This app is no longer on your phone" else "There is no app for this on your phone", Toast.LENGTH_LONG).show()
    // Where another app can be picked.
    if (!opened && tap is Tap.App && tap.source == TAPPED) MainActivity.open(context, widgetId).send()
    return true
}

/** Whether the phone has something for this. */
fun isThere(context: Context, place: Place): Boolean = intents(place, null).any { it.resolveActivity(context.packageManager) != null }

/** Under this name, next to the answers for its sources, is what a widget opens when it is tapped. */
const val TAPPED = "@tapped"

/** What the person picked for a tap on the widget. Null for what it does by itself. */
fun chosenTap(answer: JsonElement?): Tap.Opens? = when (answer) {
    is JsonArray -> Tap.App(TAPPED, 0).takeIf { answer.isNotEmpty() }
    is JsonPrimitive -> Place.entries.find { it.name == answer.contentOrNull }?.let { Tap.Go(it) }
    else -> null
}

/** The first of these that the phone knows is the right one. */
private fun intents(place: Place, number: Int?): List<Intent> {
    fun app(category: String) = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category)
    fun panel(name: String) = Intent(name).takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q }
    return when (place) {
        Place.CAMERA -> listOf(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        Place.VIDEO -> listOf(Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA), Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        Place.GALLERY -> listOf(app(Intent.CATEGORY_APP_GALLERY))
        Place.PHONE -> listOf(Intent(Intent.ACTION_DIAL))
        Place.CONTACTS -> listOf(app(Intent.CATEGORY_APP_CONTACTS))
        Place.MESSAGES -> listOf(app(Intent.CATEGORY_APP_MESSAGING))
        Place.MAIL -> listOf(app(Intent.CATEGORY_APP_EMAIL))
        Place.BROWSER -> listOf(app(Intent.CATEGORY_APP_BROWSER))
        Place.SEARCH -> listOf(Intent(SearchManager.INTENT_ACTION_GLOBAL_SEARCH), Intent(Intent.ACTION_WEB_SEARCH), app(Intent.CATEGORY_APP_BROWSER))
        Place.VOICE -> listOf(Intent(Intent.ACTION_VOICE_COMMAND), Intent(RecognizerIntent.ACTION_WEB_SEARCH))
        Place.CALENDAR -> listOf(app(Intent.CATEGORY_APP_CALENDAR))
        Place.ALARMS -> listOf(Intent(AlarmClock.ACTION_SHOW_ALARMS))
        Place.TIMER -> listOfNotNull(
            number?.let { Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, it * 60).putExtra(AlarmClock.EXTRA_SKIP_UI, false) },
            Intent(AlarmClock.ACTION_SHOW_TIMERS), Intent(AlarmClock.ACTION_SHOW_ALARMS),
        )
        Place.MAPS -> listOf(app(Intent.CATEGORY_APP_MAPS))
        Place.MUSIC -> listOf(app(Intent.CATEGORY_APP_MUSIC))
        Place.CALCULATOR -> listOf(app(Intent.CATEGORY_APP_CALCULATOR))
        Place.STORE -> listOf(app(Intent.CATEGORY_APP_MARKET))
        // Android only has names for these two since version 14, but an app can use them on any.
        Place.WEATHER -> listOf(app("android.intent.category.APP_WEATHER"))
        Place.FITNESS -> listOf(app("android.intent.category.APP_FITNESS"))
        Place.SETTINGS -> listOf(Intent(Settings.ACTION_SETTINGS))
        Place.WIFI -> listOfNotNull(panel(Settings.Panel.ACTION_WIFI), Intent(Settings.ACTION_WIFI_SETTINGS))
        Place.INTERNET -> listOfNotNull(panel(Settings.Panel.ACTION_INTERNET_CONNECTIVITY), Intent(Settings.ACTION_WIRELESS_SETTINGS))
        Place.BLUETOOTH -> listOf(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        Place.NFC -> listOfNotNull(panel(Settings.Panel.ACTION_NFC), Intent(Settings.ACTION_NFC_SETTINGS), Intent(Settings.ACTION_WIRELESS_SETTINGS))
        Place.LOCATION -> listOf(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        Place.AIRPLANE -> listOf(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS), Intent(Settings.ACTION_WIRELESS_SETTINGS))
        Place.SOUND -> listOf(Intent(Settings.ACTION_SOUND_SETTINGS))
        Place.VOLUME -> listOfNotNull(panel(Settings.Panel.ACTION_VOLUME), Intent(Settings.ACTION_SOUND_SETTINGS))
        Place.DISPLAY -> listOf(Intent(Settings.ACTION_DISPLAY_SETTINGS))
        Place.BATTERY -> listOf(Intent(Intent.ACTION_POWER_USAGE_SUMMARY), Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
        Place.STORAGE -> listOf(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
        Place.NOTIFICATIONS -> listOfNotNull(
            Intent(Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS).takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU }, Intent(Settings.ACTION_SETTINGS),
        )
        Place.APPS -> listOf(Intent(Settings.ACTION_APPLICATION_SETTINGS))
    }
}

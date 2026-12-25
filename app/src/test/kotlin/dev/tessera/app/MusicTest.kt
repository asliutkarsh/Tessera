package dev.tessera.app

import android.Manifest
import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.pm.Signature
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import dev.tessera.app.data.AddOn
import dev.tessera.app.data.MusicReader
import dev.tessera.app.data.UnavailableException
import dev.tessera.app.data.motionOf
import dev.tessera.app.widget.Flipbook
import dev.tessera.app.widget.TesseraWidgetReceiver
import dev.tessera.app.widget.perform
import dev.tessera.core.MusicSource
import dev.tessera.core.motion.Control
import dev.tessera.core.motion.MotionPainter
import dev.tessera.core.motion.Tap
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** Stands in for Tessera Now Playing. */
class FakeAddOn : ContentProvider() {
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? {
        if (!isOn) return null
        return MatrixCursor(arrayOf("title", "artist", "album", "app", "playing", "position", "length", "speed", "cover")).apply { song?.let(::addRow) }
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0

    companion object {
        var isOn = true
        var song: Array<Any?>? = null

        fun plays(title: String, playing: Boolean = true, position: Long = 83_400, length: Long = 222_900, speed: Float = 1f, cover: ByteArray? = null) {
            song = arrayOf(title, "The Night Ferries", null, "a.player", if (playing) 1 else 0, position, length, speed, cover)
        }

        fun install(app: Application, isOn: Boolean = true, signature: String = "0a") {
            this.isOn = isOn
            song = null
            fun signed(name: String, by: String) = PackageInfo().apply {
                packageName = name
                @Suppress("DEPRECATION")
                signatures = arrayOf(Signature(by))
                applicationInfo = ApplicationInfo().apply { packageName = name; nonLocalizedLabel = name.substringAfter('.').replaceFirstChar(Char::uppercase) }
            }
            val packages = shadowOf(app.packageManager)
            @Suppress("DEPRECATION")
            packages.getInternalMutablePackageInfo(app.packageName).signatures = arrayOf(Signature("0a"))
            packages.installPackage(signed("dev.tessera.music", signature))
            packages.installPackage(signed("a.player", "0b"))
            Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", if (isOn) "dev.tessera.music/dev.tessera.music.SessionListener" else "")
            Robolectric.buildContentProvider(FakeAddOn::class.java).create(ProviderInfo().apply { authority = "dev.tessera.music" })
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MusicTest {
    @get:Rule val phone = PhoneRule()
    private val app: Application = RuntimeEnvironment.getApplication()
    private val store = app.graph.store
    private val reader = MusicReader(app)

    private fun cover(color: Int): ByteArray {
        val picture = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.content
    private fun JsonObject.long(key: String) = getValue(key).jsonPrimitive.long

    @Test fun `what plays has the times at which it began and will end`() {
        FakeAddOn.install(app)
        FakeAddOn.plays("Paper Lanterns")
        val data = reader.read()
        assertEquals(listOf("Paper Lanterns", "The Night Ferries", "Player", "true"), listOf("title", "artist", "app", "playing").map { data.text(it) })
        assertEquals(listOf(83L, 222L, 139L), listOf("passed", "total", "left").map { data.long(it) })
        assertEquals(83_400.0, (System.currentTimeMillis() - data.long("start")).toDouble(), 2_000.0)
        assertEquals(222_900L, data.long("end") - data.long("start"))
        assertTrue("What is not known is left out", "album" !in data && "cover" !in data && "speed" !in data)
    }

    @Test fun `what is paused has no such times, a radio has no end, and in silence there is no title`() {
        FakeAddOn.install(app)
        FakeAddOn.plays("Paper Lanterns", playing = false)
        val paused = reader.read()
        assertEquals(listOf("false", "83", "139"), listOf("playing", "passed", "left").map { paused.text(it) })
        assertTrue("start" !in paused && "end" !in paused)
        FakeAddOn.plays("News", length = 0)
        val radio = reader.read()
        assertEquals(0L, radio.long("total"))
        assertTrue("start" in radio && "end" !in radio && "left" !in radio)
        FakeAddOn.plays("Too far", position = 300_000)
        assertEquals("Not beyond the end", 0L, reader.read().long("left"))
        FakeAddOn.song = null
        assertEquals("""{"playing":false}""", reader.read().toString())
    }

    @Test fun `a talk at double speed moves twice as fast`() {
        FakeAddOn.install(app)
        FakeAddOn.plays("Talk", position = 5_000, length = 60_000, speed = 2f)
        val motion = motionOf("""{ "name": "Bar", "size": [200, 100], "data": { "talk": { "type": "music" } }, "draw": [ { "type": "rect", "width": "talk_passed * 10", "height": 100, "fill": "#ff0000" } ] }""")!!
        val drawing = MotionPainter(motion, app.graph.stages.stage(200f, 100f, mapOf("talk" to reader.read()), clocksApart = true)).paint()
        val pictures = Flipbook(app).pictures(drawing.bytes, 200, 100, 20, 3.0, isSolid = false)
        val widths = pictures.map { picture -> (0 until 200).count { Color.red(picture.getPixel(it, 50)) > 128 } }
        assertEquals("$widths", 50.0, widths.first().toDouble(), 12.0)
        assertEquals("19 pictures later, 2.85 seconds have passed: $widths", 57.0, (widths.last() - widths.first()).toDouble(), 6.0)
    }

    @Test fun `another cover has another address, and the old one is gone`() {
        FakeAddOn.install(app)
        fun files() = File(app.filesDir, "covers").listFiles().orEmpty().map { "cover:${it.name}" }
        fun shown(address: String) = app.graph.stages.pictures.sharp().find(address, 20f, 20f, null)?.let { BitmapFactory.decodeByteArray(it.bytes, 0, it.bytes.size).getPixel(5, 5) }
        FakeAddOn.plays("Red", cover = cover(Color.RED))
        val red = reader.read().text("cover")!!
        assertEquals("The same picture stays where it is", red, reader.read().text("cover"))
        assertTrue(Color.red(shown(red)!!) > 200)
        FakeAddOn.plays("Blue", cover = cover(Color.BLUE))
        val blue = reader.read().text("cover")!!
        assertTrue(red != blue && Color.blue(shown(blue)!!) > 200)
        assertEquals(listOf(blue), files())
        FakeAddOn.isOn = false
        assertThrows(UnavailableException::class.java) { reader.read() }
        assertEquals(emptyList<String>(), files())
    }

    @Test fun `only the add-on with the signature of Tessera is asked`() {
        assertEquals(AddOn.MISSING, MusicReader.addOn(app))
        assertThrows(UnavailableException::class.java) { reader.read() }
        FakeAddOn.install(app, isOn = false)
        assertEquals(AddOn.OFF, MusicReader.addOn(app))
        FakeAddOn.install(app)
        assertEquals(AddOn.ON, MusicReader.addOn(app))
        FakeAddOn.install(app, signature = "0c")
        FakeAddOn.plays("Not from us")
        assertEquals(AddOn.MISSING, MusicReader.addOn(app))
        assertThrows(UnavailableException::class.java) { reader.read() }
    }

    private fun place(appWidgetId: Int, name: String, data: String): String = runBlocking {
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(appWidgetId, AppWidgetProviderInfo().apply { provider = ComponentName(app, TesseraWidgetReceiver::class.java) })
        store.add("""{ "name": "$name", "size": [170, 170], "data": { "a": $data }, "draw": [ { "type": "text", "text": "{has(a.title) ? a.title : 'Silence'}", "fill": "#ffffff" } ] }""").also { store.place(appWidgetId, it) }
    }

    /** Null until Tessera has drawn it. */
    private fun drawn(appWidgetId: Int) = shadowOf(AppWidgetManager.getInstance(app)).getViewFor(appWidgetId)?.findViewById<android.view.View>(android.R.id.background)?.contentDescription

    private suspend fun title(widgetId: String) = store.contents(widgetId, motionOf(store.get(widgetId)!!.json)!!).first().data["a"]?.jsonObject?.text("title")

    private fun waitUntil(isTrue: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (!runBlocking { isTrue() }) {
            check(System.currentTimeMillis() < deadline) { "Took too long" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    @Test fun `news from the add-on reaches the widgets with music and no others`() {
        FakeAddOn.install(app)
        shadowOf(app).grantPermissions("dev.tessera.permission.MUSIC")
        val music = place(1, "Song", """{ "type": "music" }""")
        place(2, "Phone", """{ "type": "device" }""")
        FakeAddOn.plays("One")
        app.sendBroadcast(Intent("dev.tessera.action.MUSIC_CHANGED").setPackage(app.packageName))
        waitUntil { drawn(1) != null }
        assertEquals("Song", drawn(1))
        assertEquals("One", runBlocking { title(music) })
        assertNull(drawn(2))
    }

    @Test fun `after a tap on next the new song is there`() = runBlocking {
        FakeAddOn.install(app)
        val music = place(1, "Song", """{ "type": "music" }""")
        FakeAddOn.plays("One")
        store.refresh(listOf(MusicSource), force = true)
        FakeAddOn.plays("Two")
        perform(app, music, listOf(Tap.Switch(Control.MUTE)))
        assertEquals("One", title(music))
        perform(app, music, listOf(Tap.Switch(Control.NEXT)))
        assertEquals("Two", title(music))
        assertNotNull(drawn(1))
    }

    @Test fun `Tessera asks for nothing that Play Protect blocks in an app from a browser`() {
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
        val manifest = app.packageManager.getPackageInfo(app.packageName, flags)
        val blocked = setOf(
            Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE, Manifest.permission.BIND_ACCESSIBILITY_SERVICE, Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS,
        )
        val named = manifest.requestedPermissions.orEmpty().toList() + manifest.services.orEmpty().map { it.permission } + manifest.receivers.orEmpty().map { it.permission }
        assertTrue("dev.tessera.permission.MUSIC" in named)
        assertEquals(emptyList<String>(), named.filter { it in blocked })
        assertEquals(emptyList<Any>(), app.packageManager.queryIntentServices(Intent("android.service.notification.NotificationListenerService").setPackage(app.packageName), PackageManager.MATCH_ALL))
    }
}

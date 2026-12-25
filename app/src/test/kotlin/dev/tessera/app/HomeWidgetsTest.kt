package dev.tessera.app

import android.app.Activity
import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextClock
import android.widget.ViewFlipper
import dev.tessera.app.ui.Gallery
import dev.tessera.app.widget.HomeWidgets
import dev.tessera.app.widget.TapActivity
import dev.tessera.app.widget.TapReceiver
import dev.tessera.app.widget.TesseraWidgetReceiver
import dev.tessera.app.widget.perform
import dev.tessera.core.motion.MotionPainter
import dev.tessera.core.motion.Tap
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlin.math.abs

/** What the launcher gets, drawn as it would. The pictures end up in `app/build/widgets`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28, 34, 36], qualifiers = "w411dp-h891dp-xhdpi")
class HomeWidgetsTest {
    @get:Rule val phone = PhoneRule()
    private val app: Application = RuntimeEnvironment.getApplication()
    private val store = app.graph.store
    private val density = app.resources.displayMetrics.density
    private val output = File("build/widgets").apply { mkdirs() }
    private val gallery = Gallery(app)
    private val sdk = android.os.Build.VERSION.SDK_INT

    @Before fun startClock() = ShadowSystemClock.advanceBy(Duration.ofMillis(Instant.now().toEpochMilli()))

    private fun place(appWidgetId: Int, json: String, size: SizeF) = runBlocking {
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(appWidgetId, AppWidgetProviderInfo().apply { provider = ComponentName(app, TesseraWidgetReceiver::class.java) })
        AppWidgetManager.getInstance(app).updateAppWidgetOptions(appWidgetId, Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, size.width.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, size.height.toInt())
            putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(size))
        })
        store.add(json).also { store.place(appWidgetId, it) }
    }

    private fun show(appWidgetId: Int, size: SizeF, home: HomeWidgets = app.graph.home): View =
        show(runBlocking { home.run { views(store.placed(appWidgetId)!!, appWidgetId) } }, size)

    private fun show(views: RemoteViews, size: SizeF): View {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val parent = FrameLayout(activity)
        val view = views.apply(activity, parent)
        parent.addView(view)
        activity.setContentView(parent)
        val (width, height) = (size.width * density).toInt() to (size.height * density).toInt()
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
        return view
    }

    private fun picture(view: View, name: String): Bitmap {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File(output, "$name-$sdk.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    private fun all(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()

    @Test fun `draws at the size it has on the home screen`() {
        listOf("cat" to SizeF(371f, 182f), "fish" to SizeF(340f, 200f), "scoreboard" to SizeF(371f, 160f), "plant" to SizeF(176f, 182f)).forEachIndexed { i, (name, size) ->
            place(i + 1, gallery.json(name)!!, size)
            val view = show(i + 1, size)
            val picture = picture(view, name)
            val colors = (0 until 40).map { picture.getPixel(picture.width * (it + 1) / 42, picture.height / 2) }.distinct()
            assertTrue("$name is empty: $colors", colors.size > 10)
            // The layout itself rounds the corners from Android 12 on, which cannot be seen here.
            if (sdk < 31 || HomeWidgets.canPlay) assertEquals("$name has round corners", 0, Color.alpha(picture.getPixel(1, 1)))
        }
    }

    @Test fun `older phones get pictures of one round and real clocks`() {
        if (HomeWidgets.canPlay) return
        val size = SizeF(371f, 182f)
        place(1, gallery.json("fish")!!, size)
        val views = all(show(1, size))
        val book = views.filterIsInstance<ViewFlipper>().single()
        assertTrue("${book.childCount} pictures", book.childCount in 14..48)
        assertTrue(book.isAutoStart)
        assertTrue("The clock is there with its shadow", views.filterIsInstance<TextClock>().count { it.visibility == View.VISIBLE } == 2)
        val pictures = views.filterIsInstance<android.widget.ImageView>().map { (it.drawable as android.graphics.drawable.BitmapDrawable).bitmap }
        assertEquals("Every picture differs from the one before, so it moves", pictures.size - 1, pictures.zipWithNext().count { (a, b) -> !a.sameAs(b) })
        if (sdk == 34) pictures.forEachIndexed { i, picture -> File(output, "book-%02d.png".format(i)).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        fun Bitmap.differsFrom(other: Bitmap) = (0 until width * height step 5).sumOf { abs(Color.green(getPixel(it % width, it / width)) - Color.green(other.getPixel(it % width, it / width))) }
        val steps = pictures.zipWithNext { a, b -> a.differsFrom(b) }
        assertTrue("The end flows into the beginning: $steps, ${pictures.last().differsFrom(pictures.first())}", pictures.last().differsFrom(pictures.first()) <= 1.5 * steps.max())
        val bytes = pictures.sumOf { it.allocationByteCount.toLong() }
        assertTrue("$bytes bytes", bytes < 6L * app.resources.displayMetrics.run { widthPixels * heightPixels })
    }

    @Test fun `parts of a widget can be tapped`() = runBlocking {
        val size = SizeF(371f, 182f)
        val id = place(1, gallery.json("scoreboard")!!, size)
        val win = all(show(1, size)).single { it.contentDescription == "Add a win" }
        assertTrue(win.isClickable)
        assertTrue("${win.width} x ${win.height}", win.width in 200..300 && win.height > 200)
        assertNotNull(all(show(1, size)).single { it.contentDescription == "Take back a win" })
        repeat(3) { win.performClick() }
        assertEquals(3, shadowOf(app).broadcastIntents.count { it.component?.className == TapReceiver::class.java.name })
        suspend fun wins(): Double {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(30)
            return store.act(id, listOf(Tap.Add("wins", 0.0)))["wins"] ?: -1.0
        }
        kotlinx.coroutines.withTimeout(20_000) { while (wins() < 3) Unit }
        repeat(10) { assertEquals("Every tap counts once", 3.0, wins(), 0.0) }
    }

    private fun kinds(data: String, draw: String, more: String = "") = """{ "name": "Kinds", "size": [170, 170], "data": { $data }, "draw": [ $draw ] $more }"""

    @Test fun `a tap opens what it should, or asks for what it needs to know`() = runBlocking {
        val json = kinds(
            """"apps": { "type": "apps", "count": 2 }, "me": { "type": "text" }""", """{ "type": "circle", "r": 5, "fill": "#fff" }""",
            """, "taps": [ { "area": [0, 0, 80, 80], "do": "open:apps:0", "label": "App" }, { "area": [80, 0, 80, 80], "do": "open:alarms", "label": "Alarms" }, { "area": [0, 80, 80, 80], "do": "https://example.com", "label": "Page" } ]""",
        )
        val size = SizeF(176f, 182f)
        val id = place(1, json, size)
        fun tap(label: String): android.content.Intent {
            all(show(1, size)).single { it.contentDescription == label }.performClick()
            return shadowOf(app).nextStartedActivity
        }
        assertEquals("https://example.com", tap("Page").dataString)
        fun open(intent: android.content.Intent): android.content.Intent? {
            val activity = Robolectric.buildActivity(TapActivity::class.java, intent).setup()
            repeat(100) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) }
            return shadowOf(activity.get()).nextStartedActivity
        }
        assertEquals(android.provider.AlarmClock.ACTION_SHOW_ALARMS, open(tap("Alarms"))?.action)
        assertEquals("Nobody has said yet which app", null, open(tap("App")))
        app.graph.store.setAnswer(id, "apps", kotlinx.serialization.json.Json.parseToJsonElement("""[{ "name": "Clock", "app": "a.b/a.b.Main" }]"""))
        assertEquals(ComponentName("a.b", "a.b.Main"), open(tap("App"))?.component)
    }

    @Test fun `a tap on the widget opens what was picked for it`() = runBlocking {
        val size = SizeF(176f, 182f)
        val circle = """{ "type": "circle", "r": 5, "fill": "#fff" }"""
        fun json(text: String) = kotlinx.serialization.json.Json.parseToJsonElement(text)
        val homes = listOfNotNull(app.graph.home, if (sdk == 36) HomeWidgets(app, store, app.graph.stages, standsAlone = true) else null)
        var place = 0
        for (home in homes) {
            /** What starts at a tap, once with nothing picked, then with a place of the phone and then with an app. */
            suspend fun taps(taps: String, label: String, answers: List<String> = listOf("null", "\"WEATHER\"", """[{ "name": "Clock", "app": "a.b/a.b.Main" }]""")): List<String?> {
                val at = ++place
                val id = place(at, kinds(""""n": { "type": "counter" }""", circle, taps), size)
                return answers.map { answer ->
                    store.setAnswer(id, dev.tessera.app.widget.TAPPED, json(answer))
                    all(show(at, size, home)).first { it.contentDescription == label && it.hasOnClickListeners() }.performClick()
                    val intent = shadowOf(app).nextStartedActivity ?: return@map null
                    if (intent.component?.className == TapActivity::class.java.name) intent.data?.getQueryParameter("do") else intent.component?.shortClassName ?: intent.dataString
                }
            }
            val weather = dev.tessera.core.motion.writeTaps(listOf(Tap.Go(dev.tessera.core.motion.Place.WEATHER)))
            val picked = dev.tessera.core.motion.writeTaps(listOf(Tap.App(dev.tessera.app.widget.TAPPED, 0)))
            assertEquals(listOf(".ui.MainActivity", weather, picked), taps("", "Kinds"))
            assertEquals("a page gives way", listOf("https://example.com", weather, picked), taps(""", "taps": [ { "do": "https://example.com", "label": "Page" } ]""", "Page"))
            assertEquals("a count does not", listOf(null), taps(""", "taps": [ { "do": "add:n", "label": "One more" } ]""", "One more", listOf("\"WEATHER\"")))
            assertEquals("a part does not", listOf("https://example.com"), taps(""", "taps": [ { "area": [0, 0, 80, 80], "do": "https://example.com", "label": "Page" } ]""", "Page", listOf("\"WEATHER\"")))
        }
    }

    @Test fun `a timer that runs is counted by the phone itself`() = runBlocking {
        val size = SizeF(176f, 182f)
        val id = place(1, kinds(""""f": { "type": "timer", "minutes": 25 }""", """{ "type": "text", "x": 85, "y": 85, "text": "{f_left|m:ss}", "size": 40, "fill": "#fff" }""", """, "taps": [ { "do": "toggle:f", "label": "Start" } ]"""), size)
        val standing = picture(show(1, size), "timer-standing")
        perform(app, id, listOf(Tap.Timer("f", dev.tessera.core.Own.TimerChange.START)))
        // The clock of older phones has an alarm of its own.
        fun alarms() = shadowOf(app.getSystemService(android.app.AlarmManager::class.java)).scheduledAlarms.filter { shadowOf(it.operation).savedIntent.data?.scheme == "timer" }
        val alarm = alarms().single()
        assertEquals(25 * 60_000.0, (alarm.triggerAtTime - System.currentTimeMillis()).toDouble(), 5_000.0)
        val clocks = all(show(1, size)).filterIsInstance<Chronometer>().filter { it.visibility == View.VISIBLE }
        if (HomeWidgets.canPlay) assertEquals(0, clocks.size) else assertTrue(clocks.single().run { isCountDown && text.toString().startsWith("24:5") || text.toString() == "25:00" })
        assertTrue(standing.width > 0)
        perform(app, id, listOf(Tap.Timer("f", dev.tessera.core.Own.TimerChange.RESET)))
        assertEquals(0, alarms().size)
    }

    @Test fun `colours of the phone are there for day and night, and the wallpaper shows where nothing is`() {
        val size = SizeF(176f, 182f)
        place(1, kinds("", """{ "type": "circle", "cx": 85, "cy": 85, "r": 60, "fill": "{dark ? '#101010' : '#f0f0f0'}" }"""), size)
        val view = show(1, size)
        val picture = picture(view, "round")
        assertEquals(0, Color.alpha(picture.getPixel(8, picture.height / 2)))
        assertTrue(Color.green(picture.getPixel(picture.width / 2, picture.height / 2)) > 200)
        if (!HomeWidgets.canPlay) return
        val (day, night) = view.findViewById<ViewGroup>(R.id.day) to view.findViewById<ViewGroup>(R.id.night)
        assertEquals(listOf(View.VISIBLE, View.GONE), listOf(day.visibility, night.visibility))
        assertEquals(listOf(1, 1), listOf(day.childCount, night.childCount))
    }

    /** What the phone does as soon as an app may read the screen. The launcher of Android 16.0 closed at this. */
    @Test fun `a screen reader can look at the home screen`() {
        val size = SizeF(371f, 160f)
        place(1, gallery.json("scoreboard")!!, size)
        val views = all(show(1, size))
        views.forEach { view -> assertNotNull(view.accessibilityNodeProvider?.createAccessibilityNodeInfo(View.NO_ID) ?: view.createAccessibilityNodeInfo()) }
        assertTrue(views.any { it.contentDescription == "Add a win" })
    }

    @Test fun `the window that asks where to put a widget shows it`() {
        val view = show(runBlocking { app.graph.home.preview(gallery.json("scoreboard")!!)!! }, SizeF(371f, 160f))
        // One picture alone would be faded in again and again.
        assertTrue(all(view).none { it is ViewFlipper })
        val picture = picture(view, "asking")
        val colours = (0 until 500).map { picture.getPixel(it * 7919 % picture.width, it * 104729 % picture.height) }.toSet()
        assertTrue("${colours.size} colours", colours.size > 50)
    }

    /** Android 17 has this since version 37.2, and so far there is no such phone here. The player of the others can do the same. */
    @Test @Config(sdk = [36, 37]) fun `a drawing can go to the launcher by itself`() = runBlocking {
        val home = HomeWidgets(app, store, app.graph.stages, standsAlone = true)
        val size = SizeF(371f, 182f)
        val id = place(1, gallery.json("scoreboard")!!, size)
        // The window of Robolectric's Android 17 waits for a drawing to stop moving, so there is only one of them at a time.
        val before = if (sdk == 36) picture(show(1, size), "scoreboard-nested") else null
        val view = show(1, size, home)
        val picture = picture(view, "scoreboard-alone")
        if (before != null) {
            val same = (0 until 2000).count { i -> (i * 7919 % picture.width to i * 104729 % picture.height).let { (x, y) -> abs(Color.green(picture.getPixel(x, y)) - Color.green(before.getPixel(x, y))) < 12 } }
            assertTrue("$same of 2000 points look the same, and only some of it moves", same > 1700)
        }

        val win = all(view).single { it.contentDescription == "Add a win" }
        assertTrue("${win.width} x ${win.height}", win.width in 200..300 && win.height > 200)
        repeat(3) { win.performClick() }
        assertEquals(3, shadowOf(app).broadcastIntents.count { it.component?.className == TapReceiver::class.java.name })
        val name = dev.tessera.app.data.motionOf(store.get(id)!!.json)!!.name
        all(view).first { it !== view && it.contentDescription == name && it.hasOnClickListeners() }.performClick()
        assertEquals(dev.tessera.app.ui.MainActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)

        val places = all(view).filter { it.hasOnClickListeners() }.map { Rect(it.left, it.top, it.right, it.bottom) }
        places.forEachIndexed { i, a -> places.drop(i + 1).forEach { b -> assertTrue("$a and $b", !Rect.intersects(a, b)) } }
        assertNotNull(home.preview(gallery.json("scoreboard")!!))
    }

    /** It sees neither the drawing nor the views on top of it, but only what the document says. */
    @Test @Config(sdk = [37]) fun `a screen reader finds what can be tapped in a drawing by itself`() = runBlocking {
        val home = HomeWidgets(app, store, app.graph.stages, standsAlone = true)
        val size = SizeF(371f, 182f)
        place(1, gallery.json("scoreboard")!!, size)
        val view = show(1, size, home)
        picture(view, "scoreboard-read")
        val nodes = all(view).firstNotNullOf { it.accessibilityNodeProvider }
        val places = all(view).filter { it.hasOnClickListeners() }.groupBy { "${it.contentDescription}" }
        val read = (MotionPainter.ELSEWHERE..MotionPainter.tapId(places.size - 2)).map { nodes.createAccessibilityNodeInfo(it)!! }
        assertEquals(places.keys, read.map { "${it.contentDescription}" }.toSet())
        assertTrue(read.all { it.isClickable })
        read.drop(1).forEach { node ->
            val (said, real) = Rect().also(node::getBoundsInParent) to places.getValue("${node.contentDescription}").single()
            assertTrue("${node.contentDescription}: $said", listOf(said.left - real.left, said.top - real.top, said.width() - real.width, said.height() - real.height).all { abs(it) <= 1 })
        }
        val win = MotionPainter.ELSEWHERE + read.indexOfFirst { it.contentDescription == "Add a win" }
        assertTrue(nodes.performAction(win, AccessibilityNodeInfo.ACTION_CLICK, null))
        assertEquals("counted once", 1, shadowOf(app).broadcastIntents.count { it.component?.className == TapReceiver::class.java.name })
        assertTrue(nodes.performAction(MotionPainter.ELSEWHERE, AccessibilityNodeInfo.ACTION_CLICK, null))
        assertEquals(dev.tessera.app.ui.MainActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)
    }

    @Test @Config(sdk = [37]) fun `a drawing by itself knows day and night`() = runBlocking {
        val home = HomeWidgets(app, store, app.graph.stages, standsAlone = true)
        val size = SizeF(170f, 170f)
        place(1, """{ "name": "Mode", "size": [170, 170], "background": "{dark ? '#000080' : '#ffff00'}", "draw": [ { "type": "circle", "cx": 85, "cy": 85, "r": 20 } ] }""", size)
        assertEquals("by day", Color.YELLOW, picture(show(1, size, home), "alone-day").getPixel(85, 30))
        RuntimeEnvironment.setQualifiers("+night")
        val views = home.run { views(store.placed(1)!!, 1) }
        RuntimeEnvironment.setQualifiers("+notnight")
        fun color(isNight: Boolean): Int {
            RuntimeEnvironment.setQualifiers(if (isNight) "+night" else "+notnight")
            val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
            val view = views.apply(activity, FrameLayout(activity))
            activity.setContentView(view)
            view.measure(View.MeasureSpec.makeMeasureSpec(340, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(340, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, 340, 340)
            return picture(view, "alone-$isNight").getPixel(170, 60)
        }
        assertEquals("by day, although it was made at night", Color.YELLOW, color(isNight = false))
        assertEquals("by night", 0xFF000080.toInt(), color(isNight = true))
    }

    @Test fun `photos are in the drawing, and never too much for the launcher`() = runBlocking {
        val size = SizeF(371f, 380f)
        val noise = java.util.Random(1).let { random -> Bitmap.createBitmap(IntArray(900 * 900) { random.nextInt() or 0xFF000000.toInt() }, 900, 900, Bitmap.Config.ARGB_8888) }
        val file = File(app.cacheDir, "noise.png").apply { outputStream().use { noise.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val address = app.graph.photos.add(android.net.Uri.fromFile(file))!!
        val id = place(1, """{ "name": "Photo", "size": [360, 360], "data": { "p": { "type": "photos" } }, "draw": [ { "type": "image", "src": "p.items[0]", "width": 360, "height": 360 } ] }""", size)
        assertEquals("nothing is there before", 0, Color.alpha(picture(show(1, size), "photo-none").getPixel(300, 300)))
        app.graph.store.setAnswer(id, "p", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(address))))
        val views = app.graph.home.run { views(store.placed(1)!!, 1) }
        val parcel = android.os.Parcel.obtain().also { views.writeToParcel(it, 0) }
        if (HomeWidgets.canPlay) assertTrue("${parcel.dataSize()} bytes", parcel.dataSize() < 700_000)
        val picture = picture(show(1, size), "photo")
        assertTrue((0 until 40).map { picture.getPixel(picture.width * (it + 1) / 42, picture.height / 2) }.distinct().size > 10)
        app.graph.photos.keepOnly(emptyList())
        assertEquals("a new copy may still be waiting for its answer", 1, File(app.filesDir, "photos").listFiles()!!.size)
    }

    @Test fun `the next card of a stack comes up from below and stays`() = runBlocking {
        val card = """{ "name": "Card", "size": [170, 170], "draw": [ { "type": "rect", "width": 170, "height": 170, "fill": "%s" } ] }"""
        val motion = dev.tessera.app.data.motionOf("""{ "name": "Two", "stack": [ ${card.format("#ff0000")}, ${card.format("#00ff00")} ] }""")!!
        val data = mapOf("card" to kotlinx.serialization.json.Json.parseToJsonElement("""{ "value": 1 }"""))
        val drawing = dev.tessera.core.motion.MotionPainter(motion, app.graph.stages.stage(170f, 170f, data, before = mapOf("card" to 0.0))).paint()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val player = androidx.compose.remote.player.view.RemoteComposePlayer(activity)
        activity.setContentView(player, android.view.ViewGroup.LayoutParams(170, 170))
        player.setDocument(drawing.bytes)
        player.measure(View.MeasureSpec.makeMeasureSpec(170, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(170, View.MeasureSpec.EXACTLY))
        player.layout(0, 0, 170, 170)
        val tops = List(12) {
            val picture = Bitmap.createBitmap(170, 170, Bitmap.Config.ARGB_8888)
            player.draw(Canvas(picture))
            // The player goes by the real time.
            Thread.sleep(60)
            (0 until 170).indexOfFirst { y -> Color.green(picture.getPixel(60, y)) > 200 }
        }
        assertTrue("It begins below: $tops", tops.first() == -1 || tops.first() > 20)
        assertEquals("It only goes up: $tops", tops.map { if (it < 0) 170 else it }.sortedDescending(), tops.map { if (it < 0) 170 else it })
        assertEquals("It is there: $tops", 0, tops.last())
    }
}

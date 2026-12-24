package dev.tessera.app

import android.app.Activity
import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextClock
import android.widget.ViewFlipper
import dev.tessera.app.ui.ReadyMade
import dev.tessera.app.widget.HomeWidgets
import dev.tessera.app.widget.TapReceiver
import dev.tessera.app.widget.TesseraWidgetReceiver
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
    private val readyMade = ReadyMade.load(app)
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

    private fun show(appWidgetId: Int, size: SizeF): View {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val parent = FrameLayout(activity)
        val views = runBlocking { app.graph.home.run { views(store.placed(appWidgetId)!!, appWidgetId) } }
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
            place(i + 1, readyMade.getValue(name), size)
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
        place(1, readyMade.getValue("fish"), size)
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
        val id = place(1, readyMade.getValue("scoreboard"), size)
        val win = all(show(1, size)).single { it.contentDescription == "Add a win" }
        assertTrue(win.isClickable)
        assertTrue("${win.width} x ${win.height}", win.width in 200..300 && win.height > 200)
        assertNotNull(all(show(1, size)).single { it.contentDescription == "Take back a win" })
        repeat(3) { win.performClick() }
        // Robolectric only knows receivers that say in the manifest what they are for.
        val taps = shadowOf(app).broadcastIntents.filter { it.component?.className == TapReceiver::class.java.name }
        assertEquals(3, taps.size)
        taps.forEach { TapReceiver().onReceive(app, it) }
        val counted = kotlinx.coroutines.withTimeout(20_000) {
            var value: Double
            do {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                kotlinx.coroutines.delay(30)
                value = store.count(id, "wins", 0.0) ?: -1.0
            } while (value < 3)
            value
        }
        assertEquals(3.0, counted, 0.0)
    }
}

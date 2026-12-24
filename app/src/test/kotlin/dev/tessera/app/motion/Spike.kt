package dev.tessera.app.motion

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import dev.tessera.core.motion.Font
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.MotionPainter
import dev.tessera.core.motion.Parsed
import dev.tessera.core.motion.Stage
import dev.tessera.core.sampleData
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.util.Locale

/** Films drawings through the player of Android 16. Set MOTION_IN and MOTION_OUT to use it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Spike {
    @Test fun films() {
        ShadowSystemClock.advanceBy(Duration.ofMillis(Instant.now().toEpochMilli()))
        val input = File(System.getenv("MOTION_IN") ?: return)
        val out = File(System.getenv("MOTION_OUT")).apply { mkdirs() }
        val frames = System.getenv("MOTION_FRAMES")?.toInt() ?: 24
        val step = System.getenv("MOTION_STEP")?.toLong() ?: 125
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val report = StringBuilder()
        for (file in input.listFiles { f -> f.name.endsWith(".json") }!!.sorted()) {
            val name = file.nameWithoutExtension
            val motion = when (val parsed = Motion.parse(file.readText())) {
                is Parsed.Wrong -> { report.append("$name: ${parsed.problems}\n"); continue }
                is Parsed.Right -> parsed.motion
            }
            try {
                val stage = Stage(motion.width, motion.height, ZonedDateTime.now(), Locale.UK, measure,
                    data = motion.sources.mapNotNull { (k, v) -> v.sampleData?.let { k to it } }.toMap())
                val start = System.nanoTime()
                val drawing = MotionPainter(motion, stage).paint()
                report.append("$name: ${drawing.bytes.size} bytes, ${(System.nanoTime() - start) / 1_000_000} ms ${drawing.problems.joinToString("\n  ", "\n  ")} ${drawing.missing}\n")
                val parent = FrameLayout(activity)
                val view = RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(drawing.bytes)).build()).apply(activity, parent)
                parent.addView(view); activity.setContentView(parent)
                val w = (motion.width * 2).toInt(); val h = (motion.height * 2).toInt()
                view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); view.layout(0, 0, w, h)
                val begin = System.currentTimeMillis(); var last = begin
                for (i in 0 until frames) {
                    (begin + i * step - System.currentTimeMillis()).takeIf { it > 0 }?.let(Thread::sleep)
                    ShadowSystemClock.advanceBy(Duration.ofMillis(System.currentTimeMillis() - last)); last = System.currentTimeMillis()
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); view.draw(Canvas(bitmap))
                    File(out, "$name-%03d.png".format(i)).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                report.append("  filmed in ${System.currentTimeMillis() - begin} ms\n")
            } catch (e: Throwable) {
                report.append("$name FAILED: ${e.stackTraceToString().take(1500)}\n")
            }
        }
        File(out, "report.txt").writeText(report.toString())
    }

    private val measure = { text: String, size: Float, weight: Int, font: Font, italic: Boolean ->
        Paint().apply {
            textSize = size
            typeface = Typeface.create(when (font) { Font.SERIF -> Typeface.SERIF; Font.MONO -> Typeface.MONOSPACE; else -> Typeface.SANS_SERIF }, weight, italic)
        }.measureText(text)
    }
}

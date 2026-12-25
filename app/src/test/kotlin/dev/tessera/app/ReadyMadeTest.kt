package dev.tessera.app

import android.app.Application
import dev.tessera.app.data.motionOf
import dev.tessera.app.ui.Gallery
import dev.tessera.core.AppsSource
import dev.tessera.core.CalendarSource
import dev.tessera.core.CounterSource
import dev.tessera.core.Counters
import dev.tessera.core.DeviceSource
import dev.tessera.core.HeartSource
import dev.tessera.core.MusicSource
import dev.tessera.core.PhotosSource
import dev.tessera.core.SleepSource
import dev.tessera.core.StepsSource
import dev.tessera.core.WeatherSource
import dev.tessera.core.WorkoutsSource
import dev.tessera.core.motion.Motion
import dev.tessera.core.motion.MotionPainter
import dev.tessera.core.sampleData
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
class ReadyMadeTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val gallery = Gallery(app)
    private val motions by lazy { gallery.all.associate { it.id to checkNotNull(motionOf(gallery.json(it.id)!!)) { "${it.id} cannot be read" } } }

    private fun Motion.samples() = sources.mapValues { (name, source) -> checkNotNull(source.sampleData) { "${this.name} has no example for $name" } }

    private val Motion.hasPictures get() = sources.values.any { it is AppsSource || it is PhotosSource }

    /** Mistakes would only show on the phone of somebody for whom it is night, or who has no meetings. */
    private fun mistakes(id: String, motion: Motion, data: Map<String, JsonElement>, hour: Int = 10, x: Float = 1f, y: Float = 1f): List<String> {
        val now = ZonedDateTime.now().withHour(hour)
        val drawing = MotionPainter(motion, app.graph.stages.stage(motion.width * x, motion.height * y, data, now = now)).paint()
        return drawing.problems.map { "$id at $hour: $it" } + listOfNotNull("$id is ${drawing.bytes.size} bytes".takeIf { drawing.bytes.size > if (motion.hasPictures) 160_000 else 100_000 })
    }

    @Test fun `gallery_json lists all of them as they are`() {
        assertEquals(app.assets.list("motions")!!.map { it.removeSuffix(".json") }.sorted(), gallery.all.map { it.id }.sorted())
        gallery.all.forEach { widget ->
            val motion = motions.getValue(widget.id)
            assertEquals(motion.name, widget.name)
            assertEquals(widget.id, motion.width to motion.height, widget.width.toFloat() to widget.height.toFloat())
            assertTrue("${widget.name} is too long", widget.name.length <= 24)
        }
        assertEquals("Two have the same name", emptyList<String>(), gallery.all.groupBy { it.name.lowercase() }.filterValues { it.size > 1 }.keys.toList())
    }

    @Test fun `all of them are drawn without a mistake, also in the shapes of other launchers`() {
        val wrong = motions.flatMap { (id, motion) ->
            val data = motion.samples()
            val drawing = MotionPainter(motion, app.graph.stages.stage(motion.width, motion.height, data)).paint()
            listOf(1f to 1f, 1f to 1.2f, 0.85f to 1f).flatMap { (x, y) -> mistakes(id, motion, data, x = x, y = y) } + drawing.missing.map { "$id asks for $it" }
        }
        assertEquals(emptyList<String>(), wrong.distinct())
    }

    @Test fun `all of them can do without data, and at any hour`() {
        val wrong = motions.flatMap { (id, motion) ->
            val nothing = motion.sources.mapNotNull { (name, source) -> (source as? CounterSource)?.let { name to Counters.data(it.goal, it.resets, emptyMap(), LocalDate.now()) } }.toMap()
            val little = motion.samples().mapValues { (name, data) ->
                when (motion.sources[name]) {
                    is CounterSource -> nothing.getValue(name)
                    is StepsSource -> JsonObject(data.jsonObject + ("value" to JsonPrimitive(12)))
                    DeviceSource -> buildJsonObject { put("battery", buildJsonObject { put("level", 3); put("charging", true) }) }
                    is CalendarSource -> buildJsonObject { put("events", JsonArray(emptyList())) }
                    is MusicSource -> buildJsonObject { put("title", "Radio"); put("playing", false); put("passed", 5000); put("total", 0); put("left", 0) }
                    // What is left when only an app on the phone writes into Health Connect.
                    is SleepSource -> JsonObject(data.jsonObject - listOf("deep", "rem", "light", "awake", "stages"))
                    is HeartSource -> JsonObject(data.jsonObject.filterKeys { it == "value" || it == "time" })
                    is WorkoutsSource -> buildJsonObject {
                        listOf("value", "goal", "history").forEach { put(it, data.jsonObject.getValue(it)) }
                        put("count", 0)
                        put("items", JsonArray(emptyList()))
                    }
                    else -> data
                }
            }
            mistakes(id, motion, nothing, 3) + mistakes(id, motion, little, 17) + mistakes(id, motion, motion.samples(), 23)
        }
        assertEquals(emptyList<String>(), wrong.distinct())
    }

    @Test fun `weather widgets draw every weather, by day and by night`() {
        val skies = listOf("clear", "partly", "cloudy", "fog", "drizzle", "rain", "snow", "storm")
        val wrong = motions.filterValues { motion -> motion.sources.values.any { it is WeatherSource } }.flatMap { (id, motion) ->
            skies.flatMap { sky ->
                listOf(0, 1).flatMap { night ->
                    val data = motion.samples().mapValues { (name, data) ->
                        if (motion.sources[name] !is WeatherSource) return@mapValues data
                        val now = JsonObject(data.jsonObject.getValue("now").jsonObject + mapOf("sky" to JsonPrimitive(sky), "night" to JsonPrimitive(night)))
                        JsonObject(data.jsonObject + ("now" to now))
                    }
                    mistakes(id, motion, data, if (night == 1) 23 else 13).map { "$it ($sky)" }
                }
            }
        }
        assertEquals(emptyList<String>(), wrong.distinct())
    }

    @Test fun `they are found by their names, words and themes`() {
        fun found(search: String) = gallery.all.filter { it.matches(search) }.map { it.id }
        assertTrue("fish" in found("goldf"))
        assertTrue("hiker" in found("Steps"))
        assertTrue("mumbai" in found("weather, ind"))
        assertEquals(gallery.all.size, found("").size)
        assertEquals(emptyList<String>(), found("fish xylophone"))
        val themes = gallery.all.flatMap { it.themes }.groupingBy { it }.eachCount()
        assertEquals(gallery.themes.toSet(), themes.keys)
        assertTrue("A theme is no use for only a few: $themes", themes.values.min() >= 3 && themes.size in 4..24)
    }
}

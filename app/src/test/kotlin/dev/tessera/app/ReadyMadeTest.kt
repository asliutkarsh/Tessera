package dev.tessera.app

import android.app.Application
import dev.tessera.app.data.motionOf
import dev.tessera.app.ui.ReadyMade
import dev.tessera.core.motion.MotionPainter
import dev.tessera.core.sampleData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ReadyMadeTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Test fun `all of them are listed, and drawn without a mistake`() {
        assertEquals(app.assets.list("motions")!!.map { it.removeSuffix(".json") }.toSet(), ReadyMade.NAMES.toSet())
        ReadyMade.load(app).forEach { (name, json) ->
            val motion = checkNotNull(motionOf(json)) { "$name cannot be read" }
            val data = motion.sources.mapValues { (source, value) -> checkNotNull(value.sampleData) { "$name has no example for $source" } }
            // Also in shapes that other launchers give it.
            listOf(1f to 1f, 1f to 1.2f, 0.85f to 1f).forEach { (x, y) ->
                val drawing = MotionPainter(motion, app.graph.stages.stage(motion.width * x, motion.height * y, data)).paint()
                assertEquals(name, emptyList<Any>(), drawing.problems)
                assertEquals(name, emptySet<String>(), drawing.missing)
                assertTrue("$name is ${drawing.bytes.size} bytes", drawing.bytes.size < 100_000)
            }
        }
    }
}

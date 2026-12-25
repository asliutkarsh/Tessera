package dev.tessera.core.motion

import androidx.compose.remote.core.Operation
import androidx.compose.remote.core.RemoteComposeBuffer
import androidx.compose.remote.core.VariableProvider
import androidx.compose.remote.core.operations.DrawText
import androidx.compose.remote.core.operations.MatrixRestore
import androidx.compose.remote.core.operations.MatrixSave
import androidx.compose.remote.core.operations.TextData
import dev.tessera.core.sampleData
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertTrue
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** What several tests need to draw something and to look at the result. */
internal object Drawings {
    val FIXTURES = listOf("cat", "mumbai", "scoreboard", "water")
    val NOW: ZonedDateTime = ZonedDateTime.of(2027, 3, 4, 15, 7, 30, 0, ZoneId.of("Asia/Kolkata"))

    /** Every letter is 0.55 of its size wide. */
    val RULER = TextRuler { text, size, _, _, _ -> text.length * size * 0.55f }

    fun fixture(name: String): String = Drawings::class.java.getResource("/motions/$name.json")!!.readText()

    fun parse(json: String): Motion = when (val parsed = Motion.parse(json)) {
        is Parsed.Right -> parsed.motion
        is Parsed.Wrong -> throw AssertionError("${parsed.problems}")
    }

    fun samples(motion: Motion): Map<String, JsonElement> = motion.sources.mapNotNull { (name, source) -> source.sampleData?.let { name to it } }.toMap()

    fun stage(
        motion: Motion, data: Map<String, JsonElement> = samples(motion), hours24: Boolean = true, clocksApart: Boolean = false, still: Double? = null, dark: Boolean = false,
    ) = Stage(motion.width, motion.height, NOW, Locale.UK, RULER, data, hours24 = hours24, clocksApart = clocksApart, still = still, dark = dark)

    fun paint(json: String): Drawing = parse(json).let { MotionPainter(it, stage(it)).paint() }
}

/** A drawing as the player reads it. Reading fails for the same reasons as on a phone. */
internal class Document(bytes: ByteArray) {
    val operations: List<Operation> = ArrayList<Operation>().also { RemoteComposeBuffer.fromInputStream(bytes.inputStream()).inflateFromBuffer(it) }

    /** Such as `DrawCircle 10.0 20.0 5.0`. */
    val lines = operations.map { "$it".replace(Regex("-(0\\.0)(?!\\d)"), "$1") }

    /** The texts that are drawn and stand still. */
    val texts: List<String>

    init {
        val known = operations.filterIsInstance<TextData>().associate { it.mTextId to it.mText }
        texts = operations.filterIsInstance<DrawText>().mapNotNull { known["$it".substringAfter('[').substringBefore(']').toInt()] }

        var depth = 0
        operations.forEach {
            if (it is MatrixSave) depth++
            if (it is MatrixRestore) assertTrue("restored more than was saved", --depth >= 0)
        }
        assertTrue("$depth saves are never restored", depth == 0)
        val highest = operations.filterIsInstance<VariableProvider>().map { it.id }.filter { it < 0x100000 }.maxOrNull() ?: 0
        assertTrue("The player in Android 16 has room for 1000, and this uses $highest", highest < 1000)
    }

    fun drawn(name: String): List<String> = lines.filter { it.startsWith("$name ") }
}

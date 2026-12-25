package dev.tessera.core.motion

import dev.tessera.core.CounterReset
import dev.tessera.core.CounterSource
import dev.tessera.core.Own
import dev.tessera.core.OwnSource
import dev.tessera.core.TimerSource
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.util.Locale

/** Taps that act, things the person fills in, timers, pictures and stacks. */
class KindsTest {
    private val now = ZonedDateTime.parse("2026-12-24T10:08:20+01:00[Europe/Berlin]")
    private val millis = now.toInstant().toEpochMilli()

    private fun motion(json: String) = when (val parsed = Motion.parse(json)) {
        is Parsed.Right -> parsed.motion
        is Parsed.Wrong -> throw AssertionError(parsed.problems.toString())
    }

    private fun wrong(json: String) = (Motion.parse(json) as Parsed.Wrong).problems.map { it.toString() }

    private fun paint(
        motion: Motion, data: Map<String, JsonElement> = emptyMap(), before: Map<String, Double> = emptyMap(),
        still: Double? = null, clocksApart: Boolean = false, pictures: Pictures = Pictures { _, _, _, _ -> null },
    ) = MotionPainter(
        motion,
        Stage(motion.width, motion.height, now, Locale.US, { text, size, _, _, _ -> text.length * size * 0.5f }, data, before = before, still = still, clocksApart = clocksApart, pictures = pictures),
    ).paint()

    private fun taps(taps: String, data: String = "", values: Map<String, JsonElement> = emptyMap()) =
        paint(motion("""{ "size": [100, 100], "data": { $data }, "draw": [], "taps": [ $taps ] }"""), values)

    private val names = """"n": { "type": "counter" }, "f": { "type": "timer", "minutes": 25 }, "l": { "type": "list" }, "a": { "type": "apps" }, "p": { "type": "contacts" }, "me": { "type": "text" }"""

    @Test fun `a tap can do many things`() {
        val expected = mapOf(
            "set:n:3" to Tap.Set("n", 3.0), "roll:n:20" to Tap.Roll("n", 20), "roll:n" to Tap.Roll("n", 6), "add:n:-2" to Tap.Add("n", -2.0),
            "reset:n" to Tap.Reset("n"), "reset:f" to Tap.Timer("f", Own.TimerChange.RESET), "start:f" to Tap.Timer("f", Own.TimerChange.START),
            "toggle:f" to Tap.Timer("f", Own.TimerChange.TOGGLE), "tick:l:2" to Tap.Tick("l", 2), "edit:me" to Tap.Edit("me"), "edit:l" to Tap.Edit("l"),
            "open:a:1" to Tap.App("a", 1), "call:p" to Tap.Call("p", 0), "message:p:1" to Tap.Message("p", 1),
            "open:camera" to Tap.Go(Place.CAMERA), "open:timer:10" to Tap.Go(Place.TIMER, 10), "torch" to Tap.Switch(Control.TORCH),
            "ringer:vibrate" to Tap.Switch(Control.VIBRATE), "media:next" to Tap.Switch(Control.NEXT), "refresh" to Tap.Refresh,
        )
        expected.forEach { (text, tap) ->
            val drawing = taps("""{ "do": "$text" }""", names)
            assertEquals(text, emptyList<Problem>(), drawing.problems)
            assertEquals(text, listOf(tap), drawing.taps.single().taps)
        }
    }

    @Test fun `what a tap cannot do is said`() {
        listOf("set:n", "set:n:x", "tick:n:1", "open:me", "open:nowhere", "call:a", "start:n", "add:nobody", "torch:on", "edit:n", "a:b:c:d", "roll:n:x", "https://", "https://me:pw@a.example/", "https://a.example\\\\@b.example/").forEach {
            assertEquals(it, 1, taps("""{ "do": "$it" }""", names).problems.size)
        }
        assertTrue(taps("""{ "do": ["add:n", "open:camera"] }""", names).problems.single().message.contains("cannot share"))
        assertEquals(1, taps("""{ "do": "add:n", "if": "sin(t)" }""", names).problems.size)
    }

    @Test fun `a list that is called apps does not hide the list of all apps`() {
        fun tap(text: String) = taps("""{ "do": "$text" }""", """"apps": { "type": "apps" }""").taps.single().taps
        assertEquals(listOf(Tap.Go(Place.APPS)), tap("open:apps"))
        assertEquals(listOf(Tap.App("apps", 0)), tap("open:apps:0"))
    }

    @Test fun `names can stand for lists`() {
        val day = now.dayOfYear % 2
        val drawing = paint(motion("""{ "size": [100, 100], "let": { "tips": ["add:n", "reset:n"] }, "data": { $names }, "draw": [], "taps": [ { "do": "{tips[date('D') % 2]}" } ] }"""))
        assertEquals(emptyList<Problem>(), drawing.problems)
        assertEquals(listOf(listOf(Tap.Add("n", 1.0), Tap.Reset("n"))[day]), drawing.taps.single().taps)
    }

    @Test fun `several lines are in the middle together`() {
        fun bytes(draw: String) = paint(motion("""{ "size": [100, 100], "draw": [ $draw ] }""")).also { assertEquals(emptyList<Problem>(), it.problems) }.bytes
        fun text(text: String, more: String) = """{ "type": "text", "x": 50, "text": "$text", "size": 20, "lineHeight": 1, "fill": "#ffffff", $more }"""
        val together = bytes(text("One\\nTwo\\nSix", """"y": 50, "valign": "middle""""))
        assertArrayEquals(bytes(text("One\\nTwo\\nSix", """"y": 37.2""")), together)
    }

    @Test fun `one entry can stand for several places, and leave some out`() {
        val drawing = taps("""{ "count": 3, "if": "i != 1", "area": ["i * 20", 0, 20, 100], "do": ["set:n:{i}", "add:m"], "label": "Number {i}" }""", """"n": { "type": "counter" }, "m": { "type": "counter" }""")
        assertEquals(emptyList<Problem>(), drawing.problems)
        assertEquals(listOf(listOf(Tap.Set("n", 0.0), Tap.Add("m", 1.0)), listOf(Tap.Set("n", 2.0), Tap.Add("m", 1.0))), drawing.taps.map { it.taps })
        assertEquals(listOf("Number 0", "Number 2"), drawing.taps.map { it.label })
        assertEquals(0.4f, drawing.taps[1].left, 1e-6f)
        assertEquals("nothing happens where nothing is to be done", 0, taps("""{ "do": "{1 > 2 ? 'add:n' : ''}" }""", names).taps.size)
        assertEquals(1, taps("""{ "count": 41, "do": "add:n" }""", names).problems.size)
    }

    private fun text(drawing: Drawing) = Strings.of(drawing.bytes)

    @Test fun `a timer counts by itself, and a phone without the player gets a clock for it`() {
        val motion = motion("""{ "size": [100, 100], "data": { "f": { "type": "timer", "minutes": 25 } }, "draw": [ { "type": "text", "x": 50, "y": 50, "text": "{f_left|m:ss}", "fill": "#ffffff" } ] }""")
        val source = motion.sources.getValue("f") as TimerSource
        val stored = Own.change(source, null, Own.TimerChange.START, millis - 60_000)
        val data = mapOf("f" to Own.data(source, stored, now)!!)
        assertEquals(emptyList<Problem>(), paint(motion, data).problems)
        val ticker = paint(motion, data, clocksApart = true).clocks.single().ticker
        assertEquals(Ticker(millis + 24 * 60_000, down = true), ticker)
        assertTrue("it stands at 24 minutes in a picture", "24:00" in text(paint(motion, data, still = 0.0)))
        assertTrue("25 minutes are left before it starts", "25:00" in text(paint(motion, mapOf("f" to Own.data(source, null, now)!!))))
    }

    @Test fun `seconds can be written with hours`() {
        val motion = motion("""{ "size": [100, 100], "draw": [ { "type": "text", "text": "{3725|h:mm:ss} {3725|m:ss} {5|mm:ss}", "fill": "#ffffff" } ] }""")
        assertTrue("1:02:05 62:05 00:05" in text(paint(motion)))
    }

    @Test fun `pictures come from the phone, and are left out when there are none`() {
        val motion = motion("""{ "size": [100, 100], "data": { "pics": { "type": "photos", "count": 2 } }, "draw": [
            { "type": "image", "src": "pics.items[0]", "x": 10, "y": 10, "width": 40, "height": 80, "rx": 8, "opacity": "0.5 + 0.5 * sin(t)" },
            { "type": "image", "src": "pics.items[1]", "width": 40, "height": 40, "tint": "#ff0000", "clip": { "type": "flower", "cx": 20, "cy": 20, "r": 20 } } ] }""")
        val asked = mutableListOf<String>()
        val bytes = ByteArray(5000) { it.toByte() }
        val pictures = Pictures { address, width, height, tint -> asked += "$address $width $height $tint"; Picture(bytes, 4, 8) }
        assertEquals(0, paint(motion, pictures = pictures).pictureBytes)
        assertEquals(emptyList<String>(), asked)
        val data = mapOf("pics" to Own.data(motion.sources.getValue("pics") as OwnSource, kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive("b"))), now)!!)
        val drawing = paint(motion, data, pictures = pictures)
        assertEquals(emptyList<Problem>(), drawing.problems)
        assertEquals(listOf("a 40.0 80.0 null", "b 40.0 40.0 ${0xFFFF0000.toInt()}"), asked)
        assertEquals(10_000, drawing.pictureBytes)
    }

    @Test fun `flowers, sensors and shades of the wallpaper can be drawn`() {
        val motion = motion("""{ "size": [100, 100], "background": "@neutral50", "draw": [
            { "type": "flower", "cx": 50, "cy": 50, "r": 40, "petals": 12, "depth": 0.1, "fill": "{dark ? '@second200' : '@primary/60'}", "rotate": "0 - compass" },
            { "type": "circle", "cx": "50 + tiltX * 20", "cy": "50 + tiltY * 20", "r": 4, "fill": "@third700" },
            { "type": "text", "if": "live", "text": "{compass|0}°", "fill": "@neutral900" } ] }""")
        assertEquals(emptyList<Problem>(), paint(motion).problems)
        assertEquals(emptyList<Problem>(), paint(motion, still = 1.0).problems)
        assertTrue(motion.followsDark)
        assertFalse(paint(motion).isSeeThrough)
        assertTrue(paint(motion("""{ "size": [100, 100], "draw": [] }""")).isSeeThrough)
    }

    @Test fun `every icon can be drawn, and one that is not there names the others`() {
        assertTrue("${Icons.names.size}", Icons.names.size > 180)
        Icons.names.chunked(100).forEach { names ->
            val drawing = paint(motion("""{ "size": [100, 100], "draw": [ ${names.joinToString { """{ "type": "icon", "name": "$it", "cx": 50, "cy": 50, "size": 40, "fill": "#ffffff" }""" }} ] }"""))
            assertEquals(emptyList<Problem>(), drawing.problems)
        }
        val wrong = paint(motion("""{ "size": [100, 100], "draw": [ { "type": "icon", "name": "unicorn", "fill": "#ffffff" } ] }""")).problems.single()
        assertTrue(wrong.message, "\"unicorn\"" in wrong.message && "camera" in wrong.message)
    }

    @Test fun `something can start at a tap`() {
        val motion = motion("""{ "size": [100, 100], "data": { "n": { "type": "counter" } }, "draw": [ { "type": "rect", "width": 10, "height": 10, "rotate": "n_age", "fill": "#ffffff" } ] }""")
        assertTrue(paint(motion).bytes.contentEquals(paint(motion).bytes))
        assertFalse("after a tap it changes with time", paint(motion, before = mapOf("n" to 2.0)).bytes.contentEquals(paint(motion).bytes))
    }

    private val stack = """{ "name": "Both", "stack": [
        { "size": [360, 170], "name": "One", "data": { "n": { "type": "counter", "goal": 8 } }, "background": "#ffffff", "draw": [ { "type": "text", "text": "One {n.value}", "fill": "#000000" } ], "taps": [ { "do": "add:n" } ] },
        { "size": [170, 170], "name": "Two", "data": { "n": { "type": "counter" }, "c": { "type": "counter" } }, "draw": [ { "type": "text", "text": "Two {n.value}", "fill": "#000000" } ], "taps": [ { "do": ["reset:n", "set:c:4"] } ] } ] }"""

    @Test fun `a stack shows one drawing at a time, each with its own data`() {
        val motion = motion(stack)
        assertEquals("Both", motion.name)
        assertEquals(360f to 170f, motion.width to motion.height)
        assertEquals(setOf("0/n", "1/n", "1/c", "card"), motion.sources.keys)
        assertEquals(CounterReset.NEVER, (motion.sources.getValue("card") as CounterSource).resets)
        fun value(number: Int) = buildJsonObject { put("value", number) }
        val data = mapOf("0/n" to value(3), "1/n" to value(5))
        val first = paint(motion, data)
        assertEquals(emptyList<Problem>(), first.problems)
        assertTrue("One 3" in text(first) && "Two" !in text(first))
        assertEquals(listOf(listOf(Tap.Add("0/n", 1.0)), listOf(Tap.Add("card", 1.0))), first.taps.map { it.taps })
        val second = paint(motion, data + ("card" to value(3)), before = mapOf("card" to 2.0))
        assertTrue("Two 5" in text(second))
        assertEquals(listOf(Tap.Reset("1/n"), Tap.Set("1/c", 4.0)), second.taps.first().taps)
        assertTrue(second.isSeeThrough)
    }

    @Test fun `mistakes in a stack say where they are`() {
        assertEquals(listOf("stack[1].size: Expected [width, height], such as [360, 170]"), wrong("""{ "stack": [ { "size": [100, 100] }, { } ] }"""))
        assertEquals(1, wrong("""{ "stack": [] }""").size)
        assertEquals(1, wrong("""{ "stack": [ { "stack": [ { "size": [100, 100] } ] } ] }""").size)
        assertNotNull(motion("""{ "size": [170, 170], "stack": [ { "size": [100, 100], "draw": [] } ] }"""))
    }

    @Test fun `a song goes on by itself, and stands still while it is paused`() {
        val song = motion("""{ "size": [100, 100], "data": { "song": { "type": "music" } }, "draw": [{ "type": "text", "x": 5, "y": 50, "text": "{song_passed|m:ss}", "size": 12, "fill": "#ffffff" }] }""")
        fun data(playing: Boolean) = mapOf("song" to buildJsonObject {
            put("title", "A"); put("playing", playing); put("passed", 65); put("total", 200); put("left", 135)
            if (playing) { put("start", millis - 65_000); put("end", millis + 135_000) }
        })
        assertEquals(listOf(Ticker(millis - 65_000, down = false)), paint(song, data(true), clocksApart = true).clocks.map { it.ticker })
        val paused = paint(song, data(false), clocksApart = true)
        assertEquals(emptyList<ClockText>(), paused.clocks)
        assertEquals(emptyList<Problem>(), paused.problems + paint(song).problems + paint(song, data(true)).problems)
    }

    @Test fun `a talk that plays twice as fast goes by twice as fast`() {
        val talk = motion("""{ "size": [100, 100], "data": { "talk": { "type": "music" } }, "draw": [{ "type": "text", "text": "{talk_passed|m:ss} of {talk_left|m:ss}", "fill": "#ffffff" }] }""")
        val data = mapOf("talk" to buildJsonObject {
            put("playing", true); put("passed", 60); put("total", 600); put("left", 540); put("start", millis - 60_000); put("end", millis + 540_000); put("speed", 2)
        })
        assertEquals(listOf("1:20 of 8:40"), Document(paint(talk, data, still = 10.0).bytes).texts)
        assertEquals(emptyList<Problem>(), paint(talk, data).problems)
        // Older phones let a clock of Android count, and that knows only one speed. So there it stands still until it is drawn again.
        val drawn = paint(talk, data, clocksApart = true, still = 0.0)
        assertEquals(emptyList<ClockText>(), paint(motion("""{ "size": [100, 100], "data": { "talk": { "type": "music" } }, "draw": [{ "type": "text", "text": "{talk_left|m:ss}", "fill": "#ffffff" }] }"""), data, clocksApart = true).clocks)
        assertEquals(listOf("1:00 of 9:00"), Document(drawn.bytes).texts)
    }

    @Test fun `the examples have everything that the guide promises`() {
        val shapes = """
            { "size": [100, 100], "data": { "song": { "type": "music" }, "night": { "type": "sleep" }, "pulse": { "type": "heart" }, "sport": { "type": "workouts" } }, "draw": [
              { "type": "text", "text": "{song.title}{song.artist}{song.album}{song.app}{song.cover}{song.playing}{song.total}{song_left|m:ss}", "size": 9 },
              { "type": "text", "text": "{night.value}{night.goal}{night_shown}{night.start|time}{night.end|time}{night.deep}{night.rem}{night.light}{night.awake}{night.history[6]}", "size": 9 },
              { "type": "repeat", "over": "night.stages", "as": "part", "count": 20, "draw": [{ "type": "rect", "x": "part.from * 90", "width": "(part.to - part.from) * 90", "y": "part.stage == 'deep' ? 1 : 2", "height": 4, "fill": "#ffffff" }] },
              { "type": "text", "text": "{pulse.value}{pulse.time|time}{pulse.low}{pulse.high}{pulse.average}{pulse.resting}", "size": 9 },
              { "type": "chart", "x": 0, "y": 0, "width": 90, "height": 30, "over": "pulse.hours", "as": "h", "value": "h.average", "stroke": "#ffffff" },
              { "type": "text", "text": "{sport.value}{sport.goal}{sport_shown}{sport.count}{sport.history[6]}{sport.items[0].title}{sport.items[0].start|time}{sport.items[0].minutes}{sport.items[0].distance}{sport.items[0].calories}", "size": 9 },
              { "type": "icon", "name": "{sport.items[0].icon}", "cx": 50, "cy": 50, "size": 20, "fill": "#ffffff" }
            ] }"""
        val drawing = motion(shapes).let { paint(it, Drawings.samples(it)) }
        assertEquals(emptyList<Any>(), drawing.problems + drawing.missing)
    }
}

/** The texts in a drawing, one after the other. */
private object Strings {
    fun of(bytes: ByteArray) = String(bytes, Charsets.UTF_8)
}

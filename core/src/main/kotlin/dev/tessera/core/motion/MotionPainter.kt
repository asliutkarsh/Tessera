package dev.tessera.core.motion

import androidx.compose.remote.core.RcPlatformServices
import androidx.compose.remote.core.operations.Header
import androidx.compose.remote.core.operations.TextFromFloat
import androidx.compose.remote.core.operations.Theme
import androidx.compose.remote.core.operations.TimeAttribute
import androidx.compose.remote.core.operations.layout.managers.BoxLayout
import androidx.compose.remote.core.semantics.AccessibleComponent
import androidx.compose.remote.core.semantics.CoreSemantics
import androidx.compose.remote.creation.Rc
import androidx.compose.remote.creation.RemoteComposeWriter
import androidx.compose.remote.creation.modifiers.RecordingModifier
import androidx.compose.remote.creation.modifiers.SemanticsModifier
import dev.tessera.core.AppsSource
import dev.tessera.core.AskedSource
import dev.tessera.core.ContactsSource
import dev.tessera.core.CounterSource
import dev.tessera.core.ListSource
import dev.tessera.core.MusicSource
import dev.tessera.core.Own
import dev.tessera.core.Source
import dev.tessera.core.TimerSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.min

/**
 * Turns a [Motion] into a document for the animation player that is part of Android 16.
 * Everything that only depends on the time runs in the player, so nothing wakes the app while a widget moves.
 */
class MotionPainter private constructor(private val motion: Motion, private val stage: Stage, private val card: Card?, private val paper: Paper) {
    constructor(motion: Motion, stage: Stage) : this(motion, stage, null, Paper(motion, stage))

    /** Which place in a stack the drawing has. */
    private class Card(val index: Int, val count: Int, val name: String)

    /** What the player is going to read, and what is in it already. The drawings for the day and for the night can share one. */
    private class Paper(motion: Motion, stage: Stage) {
        val writer = RemoteComposeWriter(
            RcPlatformServices.None, API_LEVEL,
            RemoteComposeWriter.hTag(Header.DOC_WIDTH, ceil(stage.width).toInt()),
            RemoteComposeWriter.hTag(Header.DOC_HEIGHT, ceil(stage.height).toInt()),
            RemoteComposeWriter.hTag(Header.DOC_CONTENT_DESCRIPTION, motion.name),
        )
        val pictures = mutableMapOf<Picture, Int>()
        val paths = mutableMapOf<List<Int>, Int>()
        val kept = mutableMapOf<List<Int>, Float>()
        var parts = 0

        /** When the player shows what is written from here on: by day, by night or always. */
        var theme = Theme.UNSPECIFIED
            set(value) {
                field = value
                writer.setTheme(value)
            }

        /** For what both drawings use, which the player has to keep up to date at any time. */
        inline fun <T> always(write: () -> T): T {
            if (theme == Theme.UNSPECIFIED) return write()
            val before = theme
            theme = Theme.UNSPECIFIED
            return try {
                write()
            } finally {
                theme = before
            }
        }
    }

    private val writer get() = paper.writer
    private val texts = Texts(stage.locale, stage.now.zone, stage.hours24)

    /** For what is not meant for people. In German a half is 0,5, and in a path that is two numbers. */
    private val plain = Texts(Locale.ROOT, stage.now.zone, stage.hours24)
    private val problems = mutableListOf<Problem>()
    private val taps = mutableListOf<TapArea>()
    private val missing = mutableSetOf<String>()
    private val clocks = mutableListOf<ClockText>()
    private var isFull = false
    private var drawn = 0
    private var spent = 0L

    /** How far the shape that is drawn now was moved by the painter itself, which its gradient must not follow. */
    private var moved: Pair<Float, Float>? = null

    /** The current shape, after the groups around it. */
    private val above = ArrayDeque<Fields>()

    /** The moment to draw, for a picture that stands still. */
    private var still = stage.still

    private val scale = min(stage.width / motion.width, stage.height / motion.height)

    /** The edges of what can be seen, in the units of the drawing. A widget rarely has exactly the shape that was drawn for. */
    private val marginX = (stage.width / scale - motion.width) / 2
    private val marginY = (stage.height / scale - motion.height) / 2

    /** Names that hold for a part of the drawing. */
    private inner class Names(private val parent: Names?) : Scope {
        private val values = mutableMapOf<String, Value>()

        operator fun set(name: String, value: Value) {
            // Worked out once per frame, however often it is used.
            values[name] = if (value is Value.Live && value.code.size > 1) Value.Live(floatArrayOf(keep(value.code))) else value
        }

        override fun find(name: String): Value? = values[name] ?: parent?.find(name) ?: if (parent == null) builtIn(name)?.also { set(name, it) } else null

        /** The same names at the moment that everything stands [still] at. */
        fun again(): Names = if (this === names) root() else Names(parent?.again()).also { it.values += values }

        override fun call(name: String, arguments: List<Value>): Value? = when (name to arguments.size) {
            "date" to 1 -> Value.Text(texts.format(stage.now, text(arguments[0])))
            "date" to 2, "time" to 2 -> Value.Text(texts.date(arguments[0], text(arguments[1])))
            "until" to 1 -> between(arguments[0], down = true)
            "since" to 1 -> between(arguments[0], down = false)
            "clock" to 1 -> clock(text(arguments[0]))
            "upper" to 1 -> Value.Text(text(arguments[0]).uppercase(stage.locale))
            "lower" to 1 -> Value.Text(text(arguments[0]).lowercase(stage.locale))
            else -> null
        }

        override fun keep(code: FloatArray): Float = paper.kept.getOrPut(code.map(Float::toRawBits)) {
            if (paper.parts > MAX_MOVING) throw TooMuch()
            part { writer.floatExpression(code, null) }
        }

        override fun missed(path: String) {
            missing += path
        }

        override fun spend(work: Int) {
            spent += work
            if (spent > MAX_WORK) throw TooMuch("There is too much to work out in this drawing. Use fewer sums over long lists")
        }
    }

    private class TooMuch(message: String = "Too much in this drawing changes with time. Use fewer moving shapes, or smaller repeats") : FormulaException(message)

    /** Everything that the player has to remember goes through here, because it can only remember so much. */
    private inline fun <T> part(make: () -> T): T {
        if (++paper.parts > MAX_PARTS) throw TooMuch()
        return paper.always(make)
    }

    private fun live(vararg code: Float) = Value.Live(code)

    private fun builtIn(name: String): Value? = when (name) {
        // Follows the clock and not the moment of drawing, so that nothing jumps when a widget is drawn again.
        "t" -> still?.let(Value::Num) ?: live(Rc.Time.CONTINUOUS_SEC)
        "loop" -> Value.Num(motion.loop)
        "p" -> if (still != null) Value.Num(still!! / motion.loop % 1) else formula("fract(t / loop)")
        "enter" -> if (still != null || !stage.entering) Value.Num(1.0) else formula("easeOut(age / 0.9)")
        "age" -> if (still != null) Value.Num(1000.0) else live(Rc.Time.ANIMATION_TIME)
        "hour" -> if (still != null) Value.Num(stage.now.hour.toDouble()) else live(Rc.Time.TIME_IN_HR)
        "minute" -> if (still != null) Value.Num(stage.now.minute.toDouble()) else formula("minutes % 60")
        "minutes" -> if (still != null) Value.Num(stage.now.hour * 60.0 + stage.now.minute) else live(Rc.Time.TIME_IN_MIN)
        "second" -> if (still != null) Value.Num((stage.now.second + still!!) % 60) else formula("t % 60")
        "day" -> Value.Num(stage.now.dayOfMonth.toDouble())
        "month" -> Value.Num(stage.now.monthValue.toDouble())
        "year" -> Value.Num(stage.now.year.toDouble())
        "weekday" -> Value.Num(stage.now.dayOfWeek.value.toDouble())
        "yearday" -> Value.Num(stage.now.dayOfYear.toDouble())
        "time" -> clock(texts.clock)
        "dark" -> Value.of(stage.dark)
        "live" -> Value.of(isLive)
        "tiltX" -> if (isLive) smooth(formula("clamp(0 - ax / 9.81, -1, 1)", sensors)) else Value.Num(0.0)
        "tiltY" -> if (isLive) smooth(formula("clamp(ay / 9.81, -1, 1)", sensors)) else Value.Num(0.5)
        "compass" -> if (isLive) formula("(deg(atan2(east, north)) + 360) % 360", sensors) else Value.Num(0.0)
        "width" -> Value.Num(motion.width.toDouble())
        "height" -> Value.Num(motion.height.toDouble())
        "left" -> Value.Num(-marginX.toDouble())
        "top" -> Value.Num(-marginY.toDouble())
        "right" -> Value.Num((motion.width + marginX).toDouble())
        "bottom" -> Value.Num((motion.height + marginY).toDouble())
        else -> name.substringBeforeLast('_').takeIf { it in motion.sources }?.let { source ->
            when (name.substringAfterLast('_')) {
                "shown" -> shown(source)
                // Long ago, unless this is drawn because of a tap.
                "age" -> if (still == null && source in stage.before) live(Rc.Time.ANIMATION_TIME) else Value.Num(1000.0)
                "left" -> ticking(source, "end")
                "passed" -> ticking(source, "start")
                else -> null
            }
        }
    }

    /** Whether numbers can come from the player at all, and the drawing is not turned into pictures. */
    private val isLive get() = still == null && !stage.clocksApart

    /** What the phone feels, and which way is north for it. This is how Android itself works it out. */
    private val sensors by lazy {
        Names(own).also { names ->
            fun name(name: String, formula: String) { names[name] = formula(formula, names) }
            names["ax"] = live(Rc.Sensor.ACCELERATION_X)
            names["ay"] = live(Rc.Sensor.ACCELERATION_Y)
            names["az"] = live(Rc.Sensor.ACCELERATION_Z)
            names["mx"] = live(Rc.Sensor.MAGNETIC_X)
            names["my"] = live(Rc.Sensor.MAGNETIC_Y)
            names["mz"] = live(Rc.Sensor.MAGNETIC_Z)
            name("hx", "my * az - mz * ay")
            name("hz", "mx * ay - my * ax")
            // Each of them glides by itself, because the angle jumps from 359 to 0.
            names["east"] = smooth(formula("(mz * ax - mx * az) * sqrt(ax * ax + ay * ay + az * az)", names))
            names["north"] = smooth(formula("az * hx - ax * hz", names))
        }
    }

    /** Sensors speak a few times a second. In between, the number glides. */
    private fun smooth(value: Value): Value {
        val code = (value as? Value.Live)?.code ?: return value
        return live(part { writer.floatExpression(code, writer.anim(GLIDE, Rc.Animate.CUBIC_LINEAR)) })
    }

    /** The seconds that a timer or a song has left before its [edge], or has gone since then. */
    private fun ticking(timer: String, edge: String): Value? {
        if (!isTimed(timer)) return null
        val data = stage.data[timer] as? JsonObject
        fun number(key: String) = Maths(names).number(Value.of(data?.get(key)))
        val isDown = edge == "end"
        val stands = number(if (isDown) "left" else "passed")
        if (number("running") + number("playing") <= 0 || isDown && number("total") <= 0) return Value.Num(stands)
        // The seconds of a talk that plays faster than it was held go by faster too, from where it was when the data was read.
        val speed = number("speed").takeIf { it > 0 } ?: 1.0
        still?.let { return Value.Num(if (isDown) (stands - it * speed).coerceAtLeast(0.0) else stands + it * speed) }
        val moment = part { writer.addLong(number(edge).toLong()) }
        val away = live(part { writer.timeAttribute(moment, TimeAttribute.TIME_FROM_NOW_SEC) })
        val seconds = if (isDown) "away" else "(0 - away)"
        return formula("max(${if (speed == 1.0) seconds else "mix($stands, $seconds, $speed)"}, 0)", Names(own).also { it["away"] = away })
    }

    private fun isTimed(source: String) = motion.sources[source].let { it is TimerSource || it is MusicSource }

    /** The value of a counter, on its way from what it was before the last tap, or from nothing when the widget appears. */
    private fun shown(counter: String): Value {
        val now = Maths(names).number(Value.of((stage.data[counter] as? JsonObject)?.get("value")))
        val before = stage.before[counter] ?: if (stage.entering) 0.0 else now
        if (still != null || before == now) return Value.Num(now)
        return formula("mix($before, $now, easeOut(age / ${if (counter in stage.before) 0.7 else 1.4}))")
    }

    /** What the painter itself reckons with. A drawing may have its own idea of what `hour` is. */
    private val own = Names(null)
    private val names = Names(own)

    /** The names that hold for the whole drawing, apart from the ones that cannot be worked out. */
    private fun root(): Names = Names(Names(null)).also { root ->
        motion.sources.keys.forEach { root[it] = stage.data[it]?.let(Value::of) ?: Value.Data(JsonObject(emptyMap())) }
        val fields = Fields(motion.root, "", root)
        (motion.root["let"] as? JsonObject)?.forEach { (name, value) ->
            try {
                root[name] = fields.value(value)
            } catch (e: FormulaException) {
                // It has been reported already.
            }
        }
    }

    private fun formula(text: String, scope: Names = own) = Formula.parse(text).evaluate(scope)

    /** Seconds until a date and time or, if it does not count [down], since then. Never below 0. */
    private fun between(value: Value, down: Boolean): Value {
        val time = texts.time(value) ?: return Value.Missing
        val sign = if (down) 1.0 else -1.0
        val seconds = sign * ChronoUnit.MILLIS.between(stage.now, time) / 1000.0
        if (still != null || seconds <= 0) return Value.Num(seconds.coerceAtLeast(0.0))
        val moment = part { writer.addLong(time.toInstant().toEpochMilli()) }
        val passed = part { writer.timeAttribute(moment, TimeAttribute.TIME_FROM_NOW_SEC) }
        val maths = Maths(names)
        return maths.call("max", listOf(maths.call("*", listOf(live(passed), Value.Num(sign)))!!, Value.Num(0.0)))!!
    }

    /** A clock that the player keeps going. */
    private fun clock(pattern: String): Value {
        if (still != null) return Value.Text(texts.format(stage.now, pattern))
        var id: Int? = null
        fun append(part: Int) {
            id = id?.let { part { writer.textMerge(it, part) } } ?: part
        }
        CLOCK.findAll(pattern).forEach { match ->
            val part = match.value
            append(
                when (part) {
                    "HH" -> digits(formula("hour"), 2)
                    "H" -> digits(formula("hour"), 1)
                    "hh" -> digits(formula("(hour + 11) % 12 + 1"), 2)
                    "h" -> digits(formula("(hour + 11) % 12 + 1"), 1)
                    "mm" -> digits(formula("minute"), 2)
                    "ss" -> digits(formula("floor(second)"), 2)
                    "a" -> part { part { writer.textLookup(writer.addStringList("AM", "PM"), Maths(names).float(formula("hour >= 12 ? 1 : 0"))) } }
                    // Anything else about the date only changes at midnight, when the widget is drawn again.
                    else -> textId(if (part.startsWith("'")) part.trim('\'') else if (part.any(Char::isLetter)) texts.format(stage.now, part) else part)
                },
            )
        }
        return id?.let { Value.LiveText(it, pattern) } ?: Value.Text("")
    }

    /** A whole number with at least so many digits. */
    private fun digits(value: Value, atLeast: Int): Int = part {
        writer.createTextFromFloat(
            Maths(names).float(value), (if (atLeast > 1) atLeast else 9).toShort(), 0,
            (if (atLeast > 1) TextFromFloat.PAD_PRE_ZERO else TextFromFloat.PAD_PRE_NONE) or TextFromFloat.PAD_AFTER_NONE,
        )
    }

    private fun textId(text: String): Int = part { writer.addText(text.cut(MAX_TEXT)) }

    /**
     * With [night], the drawing for the dark is in the same document, and the player shows the one that suits the phone.
     * With [density], the places to tap are in it too, for a player that nothing can lie on top of. When one is tapped, it
     * tells the number from [tapId], or [ELSEWHERE].
     * [hasLayout] adds a layout with nothing in it, for a player that looks for one without checking that it is there.
     */
    fun paint(night: Stage? = null, density: Float? = null, hasLayout: Boolean = false): Drawing {
        // Fills the widget, even if the launcher makes it a little larger than it said.
        writer.setRootContentBehavior(0, ALIGN_CENTER, SIZING_SCALE, SCALE_FILL_BOUNDS)
        if (night != null) paper.theme = Theme.LIGHT
        val day = onTop()
        val isSeeThrough = day.draw()
        if (night != null) {
            paper.theme = Theme.DARK
            val dark = MotionPainter(motion, night, null, paper).onTop()
            dark.draw()
            day.isFull = day.isFull || dark.isFull
            paper.theme = Theme.UNSPECIFIED
        }
        if (density != null) day.attempt("taps") { day.places(motion.name, density) }
        if (hasLayout && density == null) writer.run { startRoot(); endRoot() }
        return day.finish(isSeeThrough)
    }

    /** Returns whether the wallpaper can be seen around or through it. */
    private fun draw(): Boolean {
        writer.save()
        writer.addClipPath(path(PathBuilder().apply { rectangle(0f, 0f, stage.width, stage.height, stage.corner) }.build()))
        writer.scale(scale, scale)
        writer.translate(marginX, marginY)

        motion.sources.keys.forEach { names[it] = stage.data[it]?.let(Value::of) ?: Value.Data(JsonObject(emptyMap())) }
        val root = Fields(motion.root, "", names)
        root.known("name", "size", "loop", "data", "let", "background", "draw", "taps", "description", "version", "author")
        attempt("let") {
            val let = motion.root["let"] ?: return@attempt
            val all = let as? JsonObject ?: throw FormulaException("Expected an object with a formula for each name")
            if (all.size > MAX_NAMES) throw FormulaException("There are more than $MAX_NAMES names")
            all.forEach { (name, value) -> attempt("let.$name") { names[name] = root.value(value) } }
        }
        var isSeeThrough = true
        attempt("background") {
            motion.root["background"]?.let { fill ->
                val whole = Box(-marginX - 1, -marginY - 1, motion.width + marginX + 1, motion.height + marginY + 1)
                if (paint(root, fill, 1.0, isStroke = false)) {
                    writer.drawRect(whole.left, whole.top, whole.right, whole.bottom)
                    isSeeThrough = false
                }
            }
        }
        // The next card of a stack comes up from below.
        if (card != null && still == null && Motion.CARD in stage.before) writer.translate(0f, Maths(own).float(formula("(1 - easeOut(age / 0.5)) * (bottom - top)")))
        val draw = motion.root["draw"] as? JsonArray
        if (draw == null) problems += Problem("draw", "Expected a list of things to draw")
        draw?.forEachIndexed { i, element -> draw(element, "draw[$i]", names, Value.Num(1.0)) }
        writer.restore()
        attempt("taps") { taps(root) }
        card?.let(::dots)
        return isSeeThrough
    }

    private fun finish(isSeeThrough: Boolean): Drawing {
        val bytes = writer.encodeToByteArray()
        if (bytes.size > MAX_BYTES) problems += Problem("", "This drawing is too large (${bytes.size / 1024} KB of at most ${MAX_BYTES / 1024} KB). Use fewer or simpler shapes")
        return Drawing(bytes, taps, problems.distinct(), missing, clocks, isSeeThrough, paper.pictures.keys.sumOf { it.bytes.size }, isFull)
    }

    /** The card of a stack that is on top, with what belongs to it. */
    private fun onTop(): MotionPainter {
        if (motion.cards.isEmpty()) return this
        val turned = (((stage.data[Motion.CARD] as? JsonObject)?.get("value") as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: 0.0).toLong()
        val index = (turned % motion.cards.size).toInt()
        fun <T> Map<String, T>.own() = filterKeys { it.startsWith("$index/") }.mapKeys { it.key.substringAfter('/') }
        val before = stage.before.own() + stage.before.filterKeys { it == Motion.CARD }
        return MotionPainter(motion.cards[index], stage.copy(data = stage.data.own(), before = before), Card(index, motion.cards.size, motion.name), paper)
    }

    /** Shows how many cards there are, at the edge where a drawing has nothing important. A tap there turns to the next one. */
    private fun dots(card: Card) {
        if (card.count < 2) return
        val x = stage.width - DOTS_EDGE
        val length = card.count * DOTS_STEP
        val top = (stage.height - length) / 2
        writer.rcPaint.setShader(0).setBlendMode(SOURCE_OVER).setStyle(0).setColor(0x59000000).commit()
        writer.drawRoundRect(x - DOTS_STEP / 2, top - 2, x + DOTS_STEP / 2, top + length + 2, DOTS_STEP / 2, DOTS_STEP / 2)
        repeat(card.count) { i ->
            writer.rcPaint.setColor(if (i == card.index) -1 else 0x80FFFFFF.toInt()).commit()
            writer.drawCircle(x, top + (i + 0.5f) * DOTS_STEP, if (i == card.index) 2.6f else 1.9f)
        }
        val reach = ((length + 40) / 2).coerceAtMost(stage.height / 2) / stage.height
        taps += TapArea(1 - 40 / stage.width, 0.5f - reach, 1f, 0.5f + reach, listOf(Tap.Add(Motion.CARD, 1.0)), "Next in ${card.name}")
    }

    private data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

    private inline fun attempt(where: String, block: () -> Unit) {
        try {
            block()
        } catch (e: FormulaException) {
            // Everything that comes after it fails in the same way, so it is only said once.
            if (e !is TooMuch || !isFull) problems += Problem(where, e.message.orEmpty())
            if (e is TooMuch) isFull = true
        }
    }

    /** The attributes of one object, read as what they should be. */
    private inner class Fields(val json: JsonObject, val where: String, val names: Names) {
        val maths = Maths(names)

        fun known(vararg keys: String) {
            (json.keys - keys.toSet()).forEach { key ->
                problems += Problem(where, "\"$key\" is not something that belongs here. Possible are ${keys.joinToString()}")
            }
        }

        operator fun contains(key: String) = json[key].let { it != null && it != JsonNull }

        fun value(json: JsonElement?): Value = when {
            json is JsonPrimitive && json.isString -> formula(json.content, names)
            else -> Value.of(json)
        }

        fun value(key: String, otherwise: Double): Value = named(key) { if (key in this) value(json[key]) else Value.Num(otherwise) }

        fun float(key: String, otherwise: Double): Float = named(key) { maths.float(value(key, otherwise)) }

        fun number(key: String, otherwise: Double): Double = named(key) { maths.number(value(key, otherwise)) }

        /** A list of numbers that may change with time. A single one counts as a list of one. */
        fun list(key: String): List<Value> = named(key) {
            when (val found = json[key]) {
                null, JsonNull -> emptyList()
                is JsonArray -> found.map(::value)
                else -> listOf(value(found))
            }
        }

        fun text(key: String): String? = (json[key] as? JsonPrimitive)?.contentOrNull

        fun need(vararg keys: String) {
            keys.firstOrNull { it !in this }?.let { throw FormulaException("\"$it\" is missing") }
        }

        fun calculate(formula: String, vararg values: Pair<String, Value>): Float {
            val scope = Names(names)
            values.forEach { (name, value) -> scope[name] = value }
            return maths.float(formula(formula, scope))
        }

        private inline fun <T> named(key: String, block: () -> T): T = try {
            block()
        } catch (e: FormulaException) {
            throw if (e is TooMuch || e.message.orEmpty().startsWith("In \"")) e else FormulaException("In \"$key\": ${e.message}")
        }
    }

    private fun draw(element: JsonElement, where: String, scope: Names, opacity: Value) {
        val json = element as? JsonObject ?: return run { problems += Problem(where, "Expected an object with a \"type\"") }
        val fields = Fields(json, where, scope)
        attempt(where) {
            if (++drawn > MAX_SHAPES) {
                if (drawn == MAX_SHAPES + 1) throw FormulaException("There are more than $MAX_SHAPES shapes. Use fewer, or smaller repeats")
                return
            }
            val condition = if ("if" in fields) fields.value(json["if"]) else Value.Num(1.0)
            if (!condition.isTrue) return
            var visible = if ("opacity" in fields) fields.maths.call("*", listOf(opacity, fields.value("opacity", 1.0)))!! else opacity
            // The player has conditions too, but in Android 16 everything inside one stands still.
            if (condition is Value.Live) visible = fields.maths.call("*", listOf(visible, fields.maths.choose(condition, Value.Num(1.0), Value.Num(0.0))))!!
            val moves = MOVES.any { it in fields }
            if (moves) writer.save()
            above += fields
            try {
                if (moves) move(fields)
                shape(fields, visible)
            } finally {
                above.removeLast()
                if (moves) writer.restore()
            }
        }
    }

    private fun move(fields: Fields) {
        val translate = fields.list("translate")
        if (translate.isNotEmpty()) writer.translate(fields.maths.float(translate[0]), fields.maths.float(translate.getOrElse(1) { Value.Num(0.0) }))
        val pivot = fields.list("pivot").takeIf { it.size == 2 } ?: middle(fields)
        val rotate = fields.list("rotate")
        val scale = fields.list("scale")
        if (rotate.size == 2 || rotate.size > 3) throw FormulaException("\"rotate\" is degrees, or [degrees, x, y]")
        if (rotate.isNotEmpty()) {
            val around = if (rotate.size == 3) rotate.drop(1) else pivot
            writer.rotate(fields.maths.float(rotate[0]), fields.maths.float(around[0]), fields.maths.float(around[1]))
        }
        if (scale.isNotEmpty()) {
            val x = fields.maths.float(scale[0])
            writer.scale(x, if (scale.size > 1) fields.maths.float(scale[1]) else x, fields.maths.float(pivot[0]), fields.maths.float(pivot[1]))
        }
        if ("clip" in fields) clip(fields)
    }

    /** What something turns around and grows from, unless it says otherwise: its own middle, or 0,0 for a path or a group. */
    private fun middle(fields: Fields): List<Value> {
        fun plus(a: String, b: String) = fields.maths.call("+", listOf(fields.value(a, 0.0), fields.maths.call("/", listOf(fields.value(b, 0.0), Value.Num(2.0)))!!))!!
        return when (fields.text("type")) {
            "circle", "ellipse", "arc", "flower", "icon" -> listOf(fields.value("cx", 0.0), fields.value("cy", 0.0))
            "rect", "chart", "image" -> listOf(plus("x", "width"), plus("y", "height"))
            "text" -> listOf(fields.value("x", 0.0), fields.value("y", 0.0))
            else -> listOf(Value.Num(0.0), Value.Num(0.0))
        }
    }

    private fun clip(fields: Fields) {
        val clip = fields.json["clip"]
        if (clip is JsonPrimitive) return writer.addClipPath(path(SvgPath.parse(words(clip.content, fields.names))))
        val shape = Fields(clip as? JsonObject ?: throw FormulaException("\"clip\" is a path, a circle or a rect"), "${fields.where}.clip", fields.names)
        val builder = PathBuilder()
        fun of(key: String) = shape.number(key, 0.0).toFloat()
        when (shape.text("type")) {
            "circle" -> builder.ellipse(of("cx"), of("cy"), of("r"), of("r"))
            "ellipse" -> builder.ellipse(of("cx"), of("cy"), of("rx"), of("ry"))
            "rect" -> {
                val edges = listOf("x", "y", "x + width", "y + height").map { edge ->
                    shape.calculate(edge, *listOf("x", "y", "width", "height").map { it to shape.value(it, 0.0) }.toTypedArray())
                }
                if (edges.any(Float::isNaN)) return writer.clipRect(edges[0], edges[1], edges[2], edges[3])
                builder.rectangle(edges[0], edges[1], edges[2], edges[3], of("rx"))
            }
            "flower" -> flower(shape, builder)
            "path" -> return writer.addClipPath(path(SvgPath.parse(words(shape.text("d").orEmpty(), fields.names))))
            else -> throw FormulaException("\"clip\" is a path, a circle, a rect or a flower")
        }
        writer.addClipPath(path(builder.build()))
    }

    private fun shape(fields: Fields, opacity: Value) {
        val maths = fields.maths
        when (val type = fields.text("type")) {
            "rect" -> {
                fields.known(*COMMON, "x", "y", "width", "height", "rx")
                fields.need("width", "height")
                val x = fields.value("x", 0.0)
                val y = fields.value("y", 0.0)
                val right = maths.float(maths.call("+", listOf(x, fields.value("width", 0.0)))!!)
                val bottom = maths.float(maths.call("+", listOf(y, fields.value("height", 0.0)))!!)
                val radius = fields.float("rx", 0.0)
                paintBoth(fields, opacity) {
                    if (radius == 0f) writer.drawRect(maths.float(x), maths.float(y), right, bottom)
                    else writer.drawRoundRect(maths.float(x), maths.float(y), right, bottom, radius, radius)
                }
            }
            "circle" -> {
                fields.known(*COMMON, "cx", "cy", "r")
                fields.need("r")
                val r = fields.float("r", 0.0)
                paintBoth(fields, opacity) { writer.drawCircle(fields.float("cx", 0.0), fields.float("cy", 0.0), r) }
            }
            "ellipse" -> {
                fields.known(*COMMON, "cx", "cy", "rx", "ry")
                fields.need("rx", "ry")
                val box = around(fields, fields.value("rx", 0.0), fields.value("ry", 0.0))
                paintBoth(fields, opacity) { writer.drawOval(box[0], box[1], box[2], box[3]) }
            }
            "arc" -> {
                fields.known(*COMMON, "cx", "cy", "r", "from", "sweep", "pie")
                fields.need("r", "sweep")
                val r = fields.value("r", 0.0)
                val box = around(fields, r, r)
                // 0 is at the top, as on a clock.
                val from = maths.float(maths.call("-", listOf(fields.value("from", 0.0), Value.Num(90.0)))!!)
                val sweep = fields.float("sweep", 0.0)
                paintBoth(fields, opacity, line = fields.value("pie", 0.0) == Value.Num(0.0)) {
                    if (fields.value("pie", 0.0).isTrue) writer.drawSector(box[0], box[1], box[2], box[3], from, sweep)
                    else writer.drawArc(box[0], box[1], box[2], box[3], from, sweep)
                }
            }
            "line" -> {
                fields.known(*COMMON, "x1", "y1", "x2", "y2")
                val ends = listOf("x1", "y1", "x2", "y2").map { fields.float(it, 0.0) }
                paintBoth(fields, opacity, line = true) { writer.drawLine(ends[0], ends[1], ends[2], ends[3]) }
            }
            "path" -> {
                fields.known(*COMMON, "d", "to", "by", "trim")
                fields.need("d")
                val from = SvgPath.parse(words(fields.text("d").orEmpty(), fields.names))
                val to = fields.text("to")?.let { SvgPath.parse(words(it, fields.names)) }
                // The player gives up on the whole drawing when it cannot match them.
                if (to != null && commands(from) != commands(to)) throw FormulaException("\"to\" needs the same commands in the same order as \"d\"")
                drawPath(fields, opacity, path(from), to?.let(::path))
            }
            "flower" -> {
                fields.known(*COMMON, "cx", "cy", "r", "petals", "depth", "trim")
                fields.need("r")
                drawPath(fields, opacity, path(PathBuilder().apply { flower(fields, this) }.build()), null)
            }
            "icon" -> icon(fields, opacity)
            "image" -> image(fields, opacity)
            "wave" -> wave(fields, opacity)
            "chart" -> chart(fields, opacity)
            "text" -> text(fields, opacity)
            "group" -> {
                fields.known(*GROUP, "draw")
                val scope = Names(fields.names)
                children(fields).forEachIndexed { i, child -> draw(child, "${fields.where}.draw[$i]", scope, opacity) }
            }
            "repeat" -> repeat(fields, opacity)
            null -> throw FormulaException("\"type\" is missing. Possible are $TYPES")
            else -> throw FormulaException("There is no type \"$type\". Possible are $TYPES")
        }
    }

    private fun flower(fields: Fields, builder: PathBuilder) = builder.flower(
        fields.number("cx", 0.0).toFloat(), fields.number("cy", 0.0).toFloat(), fields.number("r", 0.0).toFloat(),
        fields.number("petals", 9.0).toInt().coerceIn(2, 40), fields.number("depth", 0.12).toFloat().coerceIn(0f, 1f),
    )

    /** One of the [Icons], around its middle. */
    private fun icon(fields: Fields, opacity: Value) {
        fields.known(*COMMON, "name", "cx", "cy", "size")
        fields.need("name")
        val name = words(fields.text("name").orEmpty(), fields.names).trim()
        val outline = Icons.find(name) ?: throw FormulaException("There is no icon \"${name.take(30)}\". Possible are ${Icons.names.joinToString(" ")}")
        val x = fields.float("cx", 0.0)
        val y = fields.float("cy", 0.0)
        val scale = fields.number("size", 24.0).toFloat() / Icons.GRID
        // The commands in between are no numbers.
        val data = path(outline.map { if (it.isNaN()) it else (it - Icons.GRID / 2) * scale }.toFloatArray())
        writer.save()
        writer.translate(x, y)
        moved = x to y
        try {
            paintBoth(fields, opacity) { writer.drawPath(data) }
        } finally {
            moved = null
            writer.restore()
        }
    }

    /** A photo of the person or the icon of an app. Nothing at all as long as there is none. */
    private fun image(fields: Fields, opacity: Value) {
        fields.known(*GROUP, "src", "x", "y", "width", "height", "rx", "tint")
        fields.need("src", "width", "height")
        val address = when (val found = fields.value(fields.json["src"])) {
            is Value.Text -> found.value
            Value.Missing -> return
            else -> throw FormulaException("In \"src\": Expected a picture from \"data\", such as pics.items[0]")
        }
        val width = fields.number("width", 0.0).toFloat()
        val height = fields.number("height", 0.0).toFloat()
        if (width <= 0 || height <= 0) return
        val tint = fields.text("tint")?.let { Colors.parse(words(it, fields.names), stage.palette) }
        val picture = stage.pictures.find(address, width * scale, height * scale, tint) ?: return
        val id = paper.pictures.getOrPut(picture) { part { writer.addBitmap(picture.width, picture.height, picture.bytes) } }
        val alpha = if (opacity is Value.Num) opacity.value.coerceIn(0.0, 1.0).toFloat() else fields.calculate("clamp(o, 0, 1)", "o" to opacity)
        if (alpha == 0f) return
        val x = fields.value("x", 0.0)
        val y = fields.value("y", 0.0)
        val radius = fields.number("rx", 0.0).toFloat()
        writer.save()
        writer.translate(fields.maths.float(x), fields.maths.float(y))
        if (radius > 0) writer.addClipPath(path(PathBuilder().apply { rectangle(0f, 0f, width, height, radius) }.build()))
        writer.rcPaint.setShader(0).setBlendMode(SOURCE_OVER).setStyle(0).setColor(0xFF000000.toInt()).setFilterBitmap(true).setAlpha(alpha).commit()
        writer.drawBitmap(id, 0f, 0f, width, height, null)
        writer.restore()
    }

    /** Commands are written as something that is no number. */
    private fun commands(path: FloatArray): List<Int> = path.map { if (it.isNaN()) it.toRawBits() else 0 }

    private fun around(fields: Fields, rx: Value, ry: Value): List<Float> {
        val cx = fields.value("cx", 0.0)
        val cy = fields.value("cy", 0.0)
        return listOf("-" to (cx to rx), "-" to (cy to ry), "+" to (cx to rx), "+" to (cy to ry)).map { (sign, pair) ->
            fields.maths.float(fields.maths.call(sign, pair.toList())!!)
        }
    }

    private fun children(fields: Fields) = fields.json["draw"] as? JsonArray ?: throw FormulaException("\"draw\" is missing. It is the list of things to draw")

    /** Drawn once for each number or each entry of a list. That is worked out here, so it costs the player nothing. */
    private fun repeat(fields: Fields, opacity: Value) {
        fields.known(*GROUP, "draw", "count", "over", "as", "index")
        val list = if ("over" in fields) (fields.value(fields.json["over"]) as? Value.Data)?.json as? JsonArray ?: JsonArray(emptyList()) else null
        if (list == null) fields.need("count")
        val count = fields.number("count", list?.size?.toDouble() ?: 0.0).toInt().coerceIn(0, list?.size ?: MAX_REPEAT)
        val index = fields.text("index") ?: if (list == null) fields.text("as") ?: "i" else "i"
        val children = children(fields)
        for (i in 0 until count) {
            val scope = Names(fields.names)
            scope[index] = Value.Num(i.toDouble())
            if (list != null) scope[fields.text("as") ?: "item"] = Value.of(list[i])
            val before = problems.size
            children.forEachIndexed { j, child -> draw(child, "${fields.where}.draw[$j]", scope, opacity) }
            // The same mistake would only be reported again.
            if (problems.size > before) return
        }
    }

    /** Water, hills and the like: a curve that travels sideways, filled down to [depth][Fields]. */
    private fun wave(fields: Fields, opacity: Value) {
        fields.known(*COMMON, "x", "y", "width", "height", "length", "speed", "depth", "shift")
        fields.need("y")
        val length = fields.number("length", 120.0).toFloat().coerceAtLeast(8f)
        val x = fields.number("x", -marginX.toDouble()).toFloat()
        val width = fields.number("width", motion.width + 2.0 * marginX).toFloat()
        val rise = fields.number("height", 8.0).toFloat()
        val depth = fields.number("depth", 2.0 * (motion.height + marginY)).toFloat()
        val builder = PathBuilder().apply {
            var at = x - length
            move(at, 0f)
            repeat(ceil(width / length).toInt().coerceIn(0, MAX_WAVES) + 2) {
                // The control points that come closest to a sine.
                cubic(at + length * 0.182f, -rise, at + length * 0.318f, -rise, at + length / 2, 0f)
                cubic(at + length * 0.682f, rise, at + length * 0.818f, rise, at + length, 0f)
                at += length
            }
            if ("fill" in fields) {
                line(at, depth)
                line(x - length, depth)
                close()
            }
        }
        val id = path(builder.build())
        val isNarrow = x > -marginX || x + width < motion.width + marginX
        val shift = fields.calculate("(speed * t + shift) % length", "speed" to fields.value("speed", 20.0), "shift" to fields.value("shift", 0.0), "length" to Value.Num(length.toDouble()))
        val y = fields.float("y", 0.0)
        writer.save()
        if (isNarrow) writer.clipRect(x, -FAR, x + width, FAR)
        writer.translate(shift, y)
        moved = shift to y
        try {
            paintBoth(fields, opacity) { writer.drawPath(id) }
        } finally {
            moved = null
            writer.restore()
        }
    }

    /** A line through the numbers of a list. */
    private fun chart(fields: Fields, opacity: Value) {
        fields.known(*COMMON, "x", "y", "width", "height", "over", "as", "value", "min", "max", "trim", "smooth", "dot")
        fields.need("over", "width", "height")
        val list = (fields.value(fields.json["over"]) as? Value.Data)?.json as? JsonArray ?: return
        val name = fields.text("as") ?: "item"
        val numbers = list.takeLast(MAX_POINTS).mapNotNull { item ->
            val scope = Names(fields.names)
            scope[name] = Value.of(item)
            val value = if ("value" in fields) formula(fields.text("value").orEmpty(), scope) else Value.of(item)
            if (value == Value.Missing) null else Maths(scope).number(value).toFloat()
        }
        if (numbers.size < 2) return
        val low = fields.number("min", numbers.min().toDouble()).toFloat()
        val high = fields.number("max", numbers.max().toDouble()).toFloat()
        val x = fields.number("x", 0.0).toFloat()
        val y = fields.number("y", 0.0).toFloat()
        val width = fields.number("width", 0.0).toFloat()
        val height = fields.number("height", 0.0).toFloat()
        val points = numbers.mapIndexed { i, number ->
            val share = if (high > low) ((number - low) / (high - low)).coerceIn(0f, 1f) else 0.5f
            x + width * i / (numbers.size - 1) to y + height * (1 - share)
        }
        val smooth = fields.number("smooth", 1.0) > 0
        fun PathBuilder.through() {
            if (smooth) return smooth(points)
            points.forEachIndexed { i, (px, py) -> if (i == 0) move(px, py) else line(px, py) }
        }
        val line = path(PathBuilder().apply { through() }.build())
        if ("fill" in fields) {
            val area = path(PathBuilder().apply {
                through()
                line(x + width, y + height)
                line(x, y + height)
                close()
            }.build())
            if (paint(fields, fields.json.getValue("fill"), opacity, isStroke = false)) writer.drawPath(area)
        }
        val stroke = fields.json["stroke"].takeIf { "stroke" in fields } ?: return
        if (paint(fields, stroke, opacity, isStroke = true)) stroke(fields, line, null)
        val (lastX, lastY) = points.last()
        if ("dot" in fields && paint(fields, stroke, opacity, isStroke = false)) writer.drawCircle(lastX, lastY, fields.float("dot", 0.0))
    }

    private fun drawPath(fields: Fields, opacity: Value, from: Int, to: Int?) {
        val by = fields.float("by", 0.0)
        paintBoth(fields, opacity) { isStroke ->
            if (isStroke) stroke(fields, from, to?.let { it to by })
            else if (to == null) writer.drawPath(from)
            else writer.drawTweenPath(from, to, by, 0f, 1f)
        }
    }

    /** With `trim`, only the part of the line between two fractions of its length. */
    private fun stroke(fields: Fields, from: Int, tween: Pair<Int, Float>?) {
        val trim = fields.list("trim").map(fields.maths::float)
        if (trim.isEmpty() && tween == null) return writer.drawPath(from)
        val start = if (trim.size > 1) trim[0] else 0f
        val stop = trim.lastOrNull() ?: 1f
        writer.drawTweenPath(from, tween?.first ?: from, tween?.second ?: 0f, start, stop)
    }

    private fun text(fields: Fields, opacity: Value) {
        fields.known(*COMMON, "x", "y", "text", "size", "weight", "anchor", "valign", "font", "italic", "maxWidth", "lines", "lineHeight")
        fields.need("text")
        val weight = fields.number("weight", 400.0).toInt().coerceIn(100, 900)
        val font = when (fields.text("font")?.lowercase()) {
            null, "default" -> Font.DEFAULT
            "sans" -> Font.SANS
            "serif" -> Font.SERIF
            "mono", "monospace" -> Font.MONO
            else -> throw FormulaException("\"font\" is sans, serif or mono")
        }
        val italic = fields.number("italic", 0.0) > 0
        val share = when (fields.text("anchor")) {
            null, "start", "left" -> 0.0
            "middle", "center" -> 0.5
            "end", "right" -> 1.0
            else -> throw FormulaException("\"anchor\" is start, middle or end")
        }
        val size = fields.value("size", 16.0)
        val written = fields.text("text").orEmpty()
        val content = written(written, fields.names)
        val maxWidth = if ("maxWidth" in fields) fields.number("maxWidth", 0.0).toFloat() else null
        val lines = fields.number("lines", 1.0).toInt().coerceIn(1, 12)

        var shownSize = size
        var static: List<String>? = null
        if (stage.clocksApart && content is Value.LiveText && (content.clock != null || content.ticker != null)) {
            val clock = clockText(fields, content.clock.orEmpty(), share, weight, font)?.copy(ticker = content.ticker)
            if (clock != null) return run { clocks += clock }
        }
        val rows: List<Int> = when (content) {
            is Value.LiveText -> listOf(content.id)
            is Value.Text -> {
                if (content.value.isBlank()) return
                val text = content.value.cut(MAX_TEXT)
                var rows = text.split('\n')
                if (maxWidth != null && size is Value.Num) {
                    val fit = Fit(stage.ruler, weight, font, italic)
                    val fitted = fit.into(text, size.value.toFloat(), maxWidth, lines)
                    rows = fitted.lines
                    shownSize = Value.Num(fitted.size.toDouble())
                }
                static = rows
                rows.map(::textId)
            }
            else -> return
        }
        if (!paint(fields, fields.json["fill"] ?: JsonPrimitive("#ffffff"), opacity, isStroke = false)) return
        writer.rcPaint.setTextSize(fields.maths.float(shownSize)).setTypeface(font.number, weight, italic).commit()
        val step = fields.calculate("size * lineHeight", "size" to shownSize, "lineHeight" to fields.value("lineHeight", 1.25))
        val x = fields.value("x", 0.0)
        val y = fields.value("y", 0.0)
        val drop = drop(fields)
        // All lines together are in the middle, not just the first.
        val above = if (drop == MIDDLE) (rows.size - 1) / 2.0 else 0.0
        rows.forEachIndexed { i, id ->
            val baseline = fields.calculate("y + size * drop + step * i", "y" to y, "size" to shownSize, "drop" to Value.Num(drop), "step" to Value.of(step), "i" to Value.Num(i - above))
            when {
                share == 0.0 -> writer.drawTextRun(id, 0, -1, 0, -1, fields.maths.float(x), baseline, false)
                // The phone has the same fonts here and on the home screen.
                static != null -> {
                    val width = stage.ruler.width(static[i], RULER_SIZE, weight, font, italic) / RULER_SIZE
                    val start = fields.calculate("x - size * width * share", "x" to x, "size" to shownSize, "width" to Value.Num(width.toDouble()), "share" to Value.Num(share))
                    writer.drawTextRun(id, 0, -1, 0, -1, start, baseline, false)
                }
                // Only the player knows how wide this is. It can put the lower edge on a line, which is not the baseline if letters go below it.
                else -> {
                    val below = if (HOLE.replace(written, "").any(LOW_LETTERS::contains)) 0.21 else 0.0
                    val lower = fields.calculate("y + size * below", "y" to Value.of(baseline), "size" to shownSize, "below" to Value.Num(below))
                    writer.drawTextAnchored(id, fields.maths.float(x), lower, (share * 2 - 1).toFloat(), -1f, MEASURE_ALWAYS)
                }
            }
        }
    }

    /** How a clock looks at one moment, in the units of the drawing. */
    private class Look(val x: Double, val y: Double, val size: Double, val opacity: Double, val mix: Double)

    /** Null when it is turned, or stretched to one side. */
    private fun look(): Look? {
        val shapes = above.map { Fields(it.json, it.where, it.names.again()) }
        fun Fields.numbers(key: String) = list(key).map(maths::number)
        val clock = shapes.last()
        var x = clock.number("x", 0.0)
        var y = clock.number("y", 0.0)
        var size = clock.number("size", 16.0)
        y += size * drop(clock)
        var opacity = 1.0
        for (shape in shapes.asReversed()) {
            opacity *= if ("if" in shape && !shape.value(shape.json["if"]).isTrue) 0.0 else shape.number("opacity", 1.0).coerceIn(0.0, 1.0)
            val scale = shape.numbers("scale")
            val by = scale.firstOrNull() ?: 1.0
            if (shape.numbers("rotate").firstOrNull().let { it != null && abs(it) > 0.5 } || by <= 0 || abs(scale.getOrElse(1) { by } - by) > 0.05) return null
            val (pivotX, pivotY) = shape.numbers("pivot").takeIf { it.size == 2 } ?: middle(shape).map(shape.maths::number)
            val (right, down) = shape.numbers("translate").let { (it.getOrNull(0) ?: 0.0) to (it.getOrNull(1) ?: 0.0) }
            x = right + pivotX + (x - pivotX) * by
            y = down + pivotY + (y - pivotY) * by
            size *= by
        }
        val fill = clock.json["fill"] as? JsonObject
        return Look(x, y, size, opacity, if (fill != null && "mix" in fill) Fields(fill, "${clock.where}.fill", clock.names).number("by", 0.0) else 0.5)
    }

    /**
     * A clock that something else than the drawing keeps going. It stands still, in the middle of where it would float.
     * Null when it moves in a way that only a drawing can.
     */
    private fun clockText(fields: Fields, pattern: String, share: Double, weight: Int, font: Font): ClockText? {
        if (above.any { "clip" in it }) return null
        val looks = List(LOOKS) { i ->
            still = motion.loop * i / LOOKS
            try {
                look() ?: return null
            } finally {
                still = stage.still
            }
        }
        val opacity = looks.map(Look::opacity).average()
        // It comes and goes, perhaps in turns with something else in the same place.
        if (looks.minOf(Look::opacity) < opacity / 3 || opacity == 0.0) return null
        val color = when (val fill = fields.json["fill"]) {
            null, JsonNull -> 0xFFFFFFFF.toInt()
            is JsonObject -> Fields(fill, "${fields.where}.fill", fields.names).let { colors(it, if ("mix" in it) "mix" else "colors") }.let {
                if (it.isEmpty()) throw FormulaException("A gradient needs at least two \"colors\"")
                Colors.mix(it.first(), it.last(), looks.map(Look::mix).average())
            }
            else -> Colors.parse(words((fill as? JsonPrimitive)?.contentOrNull.orEmpty(), fields.names), stage.palette)
        }
        return ClockText(
            pattern,
            x = ((looks.map(Look::x).average() + marginX) * scale).toFloat(),
            baseline = ((looks.map(Look::y).average() + marginY) * scale).toFloat(),
            anchor = ClockText.Anchor.entries[(share * 2).toInt()],
            size = (looks.map(Look::size).average() * scale).toFloat(),
            weight, font, Colors.fade(color, opacity.toFloat()),
        )
    }

    /** How far below y the text stands, as a part of its size. A row of digits is about 0.72 of it high, in the fonts of Android. */
    private fun drop(fields: Fields): Double = when (fields.text("valign")) {
        null, "baseline" -> 0.0
        "middle", "center" -> MIDDLE
        "top" -> 0.74
        else -> throw FormulaException("\"valign\" is baseline, middle or top")
    }

    private fun Value.Companion.of(float: Float): Value = if (float.isNaN()) Value.Live(floatArrayOf(float)) else Value.Num(float.toDouble())

    /** Fills, then strokes. Something without either is filled, and a line is stroked, so that it can be seen. */
    private fun paintBoth(fields: Fields, opacity: Value, line: Boolean = false, draw: (isStroke: Boolean) -> Unit) {
        val hasStroke = "stroke" in fields
        val fill = fields.json["fill"].takeIf { "fill" in fields }
        if (fill != null && paint(fields, fill, opacity, isStroke = line)) draw(line)
        if (hasStroke && paint(fields, fields.json.getValue("stroke"), opacity, isStroke = true)) draw(true)
        if (fill == null && !hasStroke) throw FormulaException("This needs a \"fill\" or a \"stroke\"")
    }

    private fun paint(fields: Fields, spec: JsonElement, opacity: Double, isStroke: Boolean) = paint(fields, spec, Value.Num(opacity), isStroke)

    /** Sets the paint for one shape. False when there is nothing to see. A mistake in the fill does not stop the stroke. */
    private fun paint(fields: Fields, spec: JsonElement, opacity: Value, isStroke: Boolean): Boolean {
        val where = if (fields.where.isEmpty()) "background" else fields.where + if (spec === fields.json["fill"]) ".fill" else ".stroke"
        attempt(where) { return prepare(fields, spec, opacity, isStroke, where) }
        return false
    }

    private fun prepare(fields: Fields, spec: JsonElement, opacity: Value, isStroke: Boolean, where: String): Boolean {
        if (opacity is Value.Num && opacity.value <= 0) return false
        val paint = writer.rcPaint
        val alpha = if (opacity is Value.Num) opacity.value.coerceAtMost(1.0).toFloat() else fields.calculate("clamp(o, 0, 1)", "o" to opacity)
        val blend = fields.text("blend")
        when (spec) {
            is JsonPrimitive -> {
                val text = spec.contentOrNull?.let { if ('{' in it) words(it, fields.names) else it } ?: return false
                if (text == "none") return false
                val color = Colors.parse(text, stage.palette)
                // The opacity of the paint replaces that of the colour, so one that is known goes into the colour.
                if (alpha.isNaN()) {
                    val whole = color ushr 24
                    val both = if (whole == 0xFF) alpha else fields.calculate("a * b", "a" to Value.of(alpha), "b" to Value.Num(whole / 255.0))
                    paint.setShader(0).setColor(color or 0xFF000000.toInt()).setAlpha(both)
                } else {
                    paint.setShader(0).setColor(Colors.fade(color, alpha))
                }
            }
            is JsonObject -> {
                val gradient = Fields(spec, where, fields.names)
                if ("mix" in gradient) {
                    gradient.known("mix", "by")
                    val (from, to) = colors(gradient, "mix").takeIf { it.size == 2 } ?: throw FormulaException("\"mix\" takes two colours")
                    val by = gradient.value("by", 0.0)
                    if (by is Value.Live) {
                        val id = part { writer.addColorExpression(from, to, gradient.calculate("clamp(by, 0, 1)", "by" to by)) }
                        paint.setShader(0).setColorId(id.toInt()).setAlpha(alpha)
                    } else {
                        paint.setShader(0).setColor(Colors.fade(Colors.mix(from, to, gradient.maths.number(by)), if (alpha.isNaN()) 1f else alpha))
                        if (alpha.isNaN()) paint.setAlpha(alpha)
                    }
                } else {
                    gradient(gradient)
                    paint.setAlpha(alpha)
                }
            }
            else -> return false
        }
        if (isStroke) {
            paint.setStyle(1).setStrokeWidth(fields.float("strokeWidth", 2.0))
                .setStrokeCap(choice(fields, "cap", "butt", "round", "square"))
                .setStrokeJoin(choice(fields, "join", "miter", "round", "bevel"))
        } else {
            paint.setStyle(0)
        }
        paint.setBlendMode(BLENDS[blend] ?: if (blend == null) SOURCE_OVER else throw FormulaException("\"blend\" is one of ${BLENDS.keys.joinToString()}"))
        paint.commit()
        return true
    }

    private fun choice(fields: Fields, key: String, vararg possible: String): Int {
        val value = fields.text(key) ?: return if (key == "cap" || key == "join") 1 else 0
        return possible.indexOf(value).takeIf { it >= 0 } ?: throw FormulaException("\"$key\" is ${possible.joinToString(" or ")}")
    }

    private fun gradient(gradient: Fields) {
        gradient.known("linear", "radial", "sweep", "colors", "stops")
        val colors = colors(gradient, "colors").toIntArray()
        if (colors.size !in 2..MAX_COLORS) throw FormulaException("A gradient needs 2 to $MAX_COLORS \"colors\"")
        val stops = gradient.list("stops").map { gradient.maths.number(it).toFloat() }.toFloatArray().takeIf { it.isNotEmpty() }
        if (stops != null && stops.size != colors.size) throw FormulaException("There are ${colors.size} colours and ${stops.size} stops")
        fun points(key: String, count: Int): List<Float>? {
            val points = gradient.list(key).takeIf { it.size == count } ?: return null
            val (x, y) = moved ?: return points.map(gradient.maths::float)
            // The third number of a radial gradient is a radius.
            return points.mapIndexed { i, point ->
                if (count == 3 && i == 2) gradient.maths.float(point)
                else gradient.calculate("at - moved", "at" to point, "moved" to Value.of(if (i % 2 == 0) x else y))
            }
        }
        points("linear", 4)?.let { (x1, y1, x2, y2) -> writer.rcPaint.setLinearGradient(x1, y1, x2, y2, colors, stops, 0) }
            ?: points("radial", 3)?.let { (x, y, r) -> writer.rcPaint.setRadialGradient(x, y, r, colors, stops, 0) }
            ?: points("sweep", 2)?.let { (x, y) -> writer.rcPaint.setSweepGradient(x, y, colors, stops) }
            ?: throw FormulaException("A gradient is \"linear\": [x1, y1, x2, y2], \"radial\": [x, y, r] or \"sweep\": [x, y], together with \"colors\"")
    }

    private fun colors(fields: Fields, key: String): List<Int> = (fields.json[key] as? JsonArray).orEmpty().map {
        Colors.parse(words((it as? JsonPrimitive)?.contentOrNull ?: throw FormulaException("\"$key\" is a list of colours"), fields.names), stage.palette)
    }

    private fun path(data: FloatArray): Int = paper.paths.getOrPut(data.map(Float::toRawBits)) {
        if (data.size > MAX_PATH) throw FormulaException("This path is too long. Draw it with fewer points")
        part { writer.addPathData(data) }
    }

    /** A path, a colour or something else that only the painter reads, in which everything between { } is known now. */
    private fun words(text: String, scope: Names, language: Texts = plain): String = when (val written = written(text, scope, language)) {
        is Value.Text -> written.value
        else -> throw FormulaException("This cannot change with time")
    }

    private fun text(value: Value, language: Texts = texts): String = when (value) {
        is Value.Text -> value.value
        is Value.Num -> if (value.isKnown) language.number(value.value, null) else Texts.MISSING
        Value.Missing -> Texts.MISSING
        is Value.Data -> throw FormulaException("This is a list or an object, not text")
        is Value.Live, is Value.LiveText -> throw FormulaException("This cannot change with time")
    }

    /** Fills in `{formula}` and `{formula|pattern}`. The player puts the text together if any of it changes with time. */
    private fun written(text: String, scope: Names, language: Texts = texts): Value {
        val pieces = mutableListOf<Value>()
        // Two quotes in a row mean an apostrophe in a pattern, so pieces of text that follow each other become one.
        val known = StringBuilder()
        fun finish() {
            if (known.isNotEmpty()) pieces += Value.Text(known.toString())
            known.clear()
        }
        var length = 0
        fun add(piece: Value) {
            if (piece is Value.Text) {
                length += piece.value.length
                // The text of one { } is short, but there may be very many of them.
                if (length > Motion.MAX_LENGTH) throw FormulaException("This text is too long")
                known.append(piece.value)
            } else {
                finish()
                pieces += piece
            }
        }
        var at = 0
        HOLE.findAll(text).forEach { hole ->
            add(Value.Text(text.substring(at, hole.range.first)))
            at = hole.range.last + 1
            add(filled(hole.groupValues[1], scope, language))
        }
        add(Value.Text(text.substring(at)))
        finish()
        if (pieces.isEmpty()) return Value.Text("")
        pieces.singleOrNull()?.let { return it }
        val clock = pieces.map { if (it is Value.LiveText) it.clock else (it as Value.Text).value.let { text -> "'${text.replace("'", "''")}'" } }
        return Value.LiveText(
            pieces.map { if (it is Value.LiveText) it.id else textId((it as Value.Text).value) }.reduce { all, piece -> part { writer.textMerge(all, piece) } },
            if (null in clock) null else clock.joinToString(""),
        )
    }

    private fun filled(hole: String, scope: Names, language: Texts): Value {
        val pattern = patternIn(hole)
        val formula = formulaIn(hole)
        val value = formula(formula, scope)
        return when {
            value is Value.LiveText -> value
            pattern != null && DURATION.matches(pattern) && (value is Value.Live || value is Value.Num && value.isKnown) -> duration(value, pattern, ticker(formula))
            value == Value.Missing || value is Value.Num && !value.isKnown -> Value.Text(Texts.MISSING)
            value is Value.Live -> {
                val decimals = pattern?.substringAfter('.', "")?.length ?: 0
                val whole = pattern?.substringBefore('.')?.count { it == '0' } ?: 1
                if (decimals == 0) return Value.LiveText(digits(Maths(scope).call("round", listOf(value))!!, whole))
                Value.LiveText(part { writer.createTextFromFloat(Maths(scope).float(value), 9, decimals.toShort(), TextFromFloat.PAD_PRE_NONE or TextFromFloat.PAD_AFTER_ZERO) })
            }
            pattern != null && Texts.isDate(pattern) -> Value.Text(language.date(value, pattern))
            pattern != null -> try {
                Value.Text(language.number(Maths(scope).number(value), pattern))
            } catch (e: IllegalArgumentException) {
                throw FormulaException("\"$pattern\" is not a pattern for numbers. Use one such as 0, 0.0 or #,##0")
            }
            else -> Value.Text(text(value, language))
        }
    }

    /** So many seconds as `m:ss` or `h:mm:ss`. The first part goes on counting, so an hour and a half can be 90:00. */
    private fun duration(value: Value, pattern: String, ticker: Ticker?): Value {
        val scope = Names(own).also { it["x"] = value }
        val parts = pattern.split(':')
        val formulas = if (parts.size == 3) listOf("floor(x / 3600)", "floor(x / 60) % 60", "floor(x) % 60") else listOf("floor(x / 60)", "floor(x) % 60")
        val numbers = formulas.map { formula(it, scope) }
        if (value is Value.Num) return Value.Text(numbers.mapIndexed { i, number -> texts.number(Maths(own).number(number), "0".repeat(parts[i].length)) }.joinToString(":"))
        val ids = numbers.mapIndexed { i, number -> digits(number, parts[i].length) }
        val colon = textId(":")
        return Value.LiveText(ids.reduce { all, id -> part { writer.textMerge(part { writer.textMerge(all, colon) }, id) } }, ticker = ticker)
    }

    /** What something else than the drawing can count, if [formula] is no more than the time of a running timer. */
    private fun ticker(formula: String): Ticker? {
        val timer = formula.substringBeforeLast('_')
        val data = stage.data[timer].takeIf { isTimed(timer) } as? JsonObject ?: return null
        // It counts seconds as they are, and those of a talk at double speed are shorter.
        if (((data["speed"] as? JsonPrimitive)?.doubleOrNull ?: 1.0) != 1.0) return null
        fun moment(key: String) = (data[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
        return when (formula.substringAfterLast('_')) {
            "left" -> moment("end")?.let { Ticker(it, down = true) }
            "passed" -> moment("start")?.let { Ticker(it, down = false) }
            else -> null
        }
    }

    private fun taps(root: Fields) {
        val taps = motion.root["taps"] ?: return
        val list = taps as? JsonArray ?: throw FormulaException("Expected a list of taps")
        list.forEachIndexed { i, entry ->
            if (this.taps.size > MAX_TAPS) return@forEachIndexed
            attempt("taps[$i]") {
                val json = entry as? JsonObject ?: throw FormulaException("Expected an object with \"do\"")
                val all = Fields(json, "taps[$i]", root.names)
                all.known("area", "do", "label", "if", "count", "index")
                val count = if ("count" in all) all.number("count", 0.0).toInt().coerceIn(0, MAX_TAPS + 1) else 1
                for (k in 0 until count) tap(Fields(json, all.where, Names(root.names).also { if ("count" in all) it[all.text("index") ?: "i"] = Value.Num(k.toDouble()) }))
            }
        }
        // A launcher gets one more view for each of them.
        if (this.taps.size > MAX_TAPS) problems += Problem("taps", "There are more than $MAX_TAPS places to tap, which is as many as are possible")
    }

    /** Writes the places to tap into the document. A player says nothing about which of two goes first, so none may cover another. */
    private fun places(name: String, density: Float) {
        val places = listOf(TapArea(0f, 0f, 1f, 1f, emptyList(), name)) + taps
        places.forEachIndexed { i, place ->
            fun box(area: TapArea) = Box(area.left * stage.width, area.top * stage.height, area.right * stage.width, area.bottom * stage.height)
            // The later ones lie on top.
            val pieces = places.drop(i + 1).fold(listOf(box(place))) { left, above -> left.flatMap { it.without(box(above)) } }
            pieces.filter { i > 0 || min(it.right - it.left, it.bottom - it.top) >= MIN_ELSEWHERE }.forEachIndexed { n, piece ->
                part { writer.addClickArea(if (i == 0) ELSEWHERE else tapId(i - 1), place.label, piece.left * density, piece.top * density, piece.right * density, piece.bottom * density, "$n") }
            }
        }
        part { labels(places, density) }
    }

    /**
     * The same places once more, for a screen reader, which sees what is in a layout and nothing else. They are never drawn. With
     * the number of a place, the player takes a click on one of them for a tap on that place.
     */
    private fun labels(places: List<TapArea>, density: Float) = writer.run {
        startRoot()
        startBox(RecordingModifier().fillMaxSize(), BoxLayout.START, BoxLayout.TOP)
        places.forEachIndexed { i, place ->
            fun px(share: Float, length: Float) = share * length * density
            startBox(RecordingModifier().padding(px(place.left, stage.width), px(place.top, stage.height), 0f, 0f), BoxLayout.START, BoxLayout.TOP)
            val label = CoreSemantics(textCreateId(place.label), AccessibleComponent.Role.BUTTON.ordinal.toByte(), 0, 0, AccessibleComponent.Mode.SET.ordinal, true, true)
            box(
                RecordingModifier().componentId(if (i == 0) ELSEWHERE else tapId(i - 1)).then(SemanticsModifier(label)).onClick()
                    .width(px(place.right - place.left, stage.width)).height(px(place.bottom - place.top, stage.height)),
            )
            endBox()
        }
        endBox()
        endRoot()
    }

    /** What is left of a box around another one. */
    private fun Box.without(other: Box): List<Box> {
        val inside = Box(maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom))
        if (inside.left >= inside.right || inside.top >= inside.bottom) return listOf(this)
        return listOf(
            Box(left, top, right, inside.top), Box(left, inside.bottom, right, bottom),
            Box(left, inside.top, inside.left, inside.bottom), Box(inside.right, inside.top, right, inside.bottom),
        ).filter { it.left < it.right && it.top < it.bottom }
    }

    private fun tap(fields: Fields) {
        if ("if" in fields && !fields.value(fields.json["if"]).also { if (it is Value.Live) throw FormulaException("In \"if\": This cannot change with time") }.isTrue) return
        val orders = when (val order = fields.json["do"]) {
            null, JsonNull -> throw FormulaException("\"do\" is missing")
            is JsonArray -> order.map { (it as? JsonPrimitive)?.contentOrNull ?: throw FormulaException("\"do\" is a text or a list of texts") }
            else -> listOf((order as? JsonPrimitive)?.contentOrNull ?: throw FormulaException("\"do\" is a text or a list of texts"))
        }
        // One that is empty leaves something out for now, such as a field of a game that is taken.
        val taps = orders.map { words(it, fields.names).trim() }.filter { it.isNotEmpty() && it != "none" }.map(::tap)
        if (taps.isEmpty()) return
        if (taps.size > 1 && taps.any { it is Tap.Opens }) throw FormulaException("Something that opens cannot share its tap with anything else")
        val area = fields.list("area").map { fields.maths.number(it).toFloat() }
        if (area.isNotEmpty() && area.size != 4) throw FormulaException("\"area\" is [x, y, width, height]")
        val x = area.getOrElse(0) { -marginX }
        val y = area.getOrElse(1) { -marginY }
        fun across(at: Float) = ((at + marginX) * scale / stage.width).coerceIn(0f, 1f)
        fun down(at: Float) = ((at + marginY) * scale / stage.height).coerceIn(0f, 1f)
        this.taps += TapArea(
            across(x), down(y),
            across(x + area.getOrElse(2) { motion.width + 2 * marginX }), down(y + area.getOrElse(3) { motion.height + 2 * marginY }),
            taps,
            fields.text("label")?.let { words(it, fields.names, texts).cut(MAX_LABEL) } ?: motion.name,
        )
    }

    private fun tap(text: String): Tap {
        if (text == "refresh") return Tap.Refresh
        if (text.startsWith("https://")) {
            // Programs do not agree on where the name of the site is in an address with one of these before it.
            val address = text.toHttpUrlOrNull()?.takeIf { '\\' !in text && it.username.isEmpty() && it.password.isEmpty() }
            return Tap.Open(if (address == null) throw FormulaException("\"${text.take(60)}\" is not the address of a page") else text)
        }
        Control.entries.find { it.words == text }?.let { return Tap.Switch(it) }
        val parts = text.split(':').map(String::trim)
        val name = parts.getOrElse(1) { "" }
        fun wrong(): Nothing = throw FormulaException("\"${text.take(60)}\" is not something a tap can do. Possible are $TAPS")
        fun source(kind: String, isRight: (Source?) -> Boolean): String {
            if (!isRight(motion.sources[name])) throw FormulaException("There is no $kind called \"$name\" in \"data\"")
            // In a stack each drawing has its own.
            return if (card == null) name else "${card.index}/$name"
        }
        fun counter() = source("counter") { it is CounterSource }
        fun timer() = source("timer") { it is TimerSource }
        fun people() = source("list of contacts") { it is ContactsSource }
        fun number(at: Int, otherwise: Double? = null): Double =
            (if (at < parts.size) parts[at].toDoubleOrNull()?.takeIf { it.isFinite() } else otherwise) ?: throw FormulaException("\"${text.take(60)}\" does not say how much, or which one")
        fun index() = number(2, 0.0).toInt().coerceIn(0, 99)
        if (parts.size > 3) wrong()
        return when (parts[0]) {
            "add" -> Tap.Add(counter(), number(2, 1.0).takeIf { it != 0.0 } ?: throw FormulaException("\"$text\" does not say how much to add"))
            "set" -> Tap.Set(counter(), number(2))
            "roll" -> Tap.Roll(counter(), number(2, 6.0).toInt().coerceIn(2, 1000))
            "reset" -> if (motion.sources[name] is TimerSource) Tap.Timer(timer(), Own.TimerChange.RESET) else Tap.Reset(counter())
            "start", "stop", "toggle" -> Tap.Timer(timer(), Own.TimerChange.valueOf(parts[0].uppercase()))
            "tick" -> Tap.Tick(source("list") { it is ListSource }, index())
            "edit" -> Tap.Edit(source("question") { it is AskedSource })
            "call" -> Tap.Call(people(), index())
            "message" -> Tap.Message(people(), index())
            "open" -> {
                val place = Place.entries.find { it.name.lowercase() == name }
                when {
                    // `open:apps` is where Android lists them, whatever a source is called.
                    motion.sources[name] is AppsSource && (place == null || parts.size > 2) -> Tap.App(source("list of apps") { it is AppsSource }, index())
                    place != null -> Tap.Go(place, if (parts.size > 2) number(2).toInt().coerceIn(1, 24 * 60) else null)
                    else -> throw FormulaException("\"$name\" cannot be opened. Possible are ${Place.entries.joinToString { it.name.lowercase() }}, or a source of the type apps")
                }
            }
            else -> wrong()
        }
    }

    companion object {
        /** The number of a tap on anything that is not one of [Drawing.taps]. */
        const val ELSEWHERE = 1

        /** The number of a tap on one of [Drawing.taps]. */
        fun tapId(index: Int): Int = ELSEWHERE + 1 + index

        /** The version of the player in Android 16. */
        private const val API_LEVEL = 6
        private const val ALIGN_CENTER = 0x22
        private const val MIDDLE = 0.36
        private const val SIZING_SCALE = 2
        private const val SCALE_FILL_BOUNDS = 6
        private const val SOURCE_OVER = 3
        private const val FAR = 10_000f
        private const val RULER_SIZE = 100f
        private const val MEASURE_ALWAYS = 4
        private const val LOW_LETTERS = "gjpqy()"

        /** Widgets travel to the launcher in one message, which holds less than 1 MB. */
        private const val MAX_BYTES = 300 * 1024
        private const val MAX_SHAPES = 700

        /**
         * The player in Android 16 keeps numbers, texts and paths in lists of 1000, of which a few are its own, and shows nothing
         * at all when there are more. What moves gets most of them, and the rest is left for the text and shapes that are drawn on top.
         */
        private const val MAX_PARTS = 940
        private const val MAX_MOVING = 860

        /** The largest drawings that come with the app need less than a hundredth of it. */
        private const val MAX_WORK = 2_000_000L

        /** The player reads texts of up to 4000 bytes, and paths of up to 20000 numbers. */
        private const val MAX_TEXT = 1000
        private const val MAX_LABEL = 100
        private const val MAX_TAPS = 40
        private const val MAX_NAMES = 500

        /** Gaps between places to tap that are narrower than this, in dp, do nothing. */
        private const val MIN_ELSEWHERE = 10f

        /** Seconds in which a number from a sensor becomes the next one. */
        private const val GLIDE = 0.22f

        /** The dots of a stack, in dp. */
        private const val DOTS_STEP = 9f
        private const val DOTS_EDGE = 9f
        private const val TAPS = "add:name, add:name:-1, set:name:3, roll:name:6, reset:name, start:name, stop:name, toggle:name, tick:name:0, edit:name, " +
            "open:name:0, open:camera, call:name:0, message:name:0, torch, ringer, volume:up, media:play, refresh and an https:// address"
        private const val MAX_PATH = 20_000
        private const val MAX_COLORS = 30
        private const val MAX_WAVES = 200

        /** How often a clock is looked at to find out where it is. */
        private const val LOOKS = 8
        private const val MAX_REPEAT = 200
        private const val MAX_POINTS = 120

        private val GROUP = arrayOf("type", "id", "comment", "if", "opacity", "translate", "rotate", "scale", "pivot", "clip")
        private val COMMON = GROUP + arrayOf("fill", "stroke", "strokeWidth", "cap", "join", "blend")
        private val MOVES = listOf("translate", "rotate", "scale", "clip")
        private const val TYPES = "rect, circle, ellipse, arc, line, path, flower, wave, text, chart, icon, image, group and repeat"
        private val BLENDS = mapOf("normal" to SOURCE_OVER, "add" to 12, "screen" to 14, "overlay" to 15, "multiply" to 24, "softlight" to 21)
        internal val HOLE = Regex("""\{([^{}]*)\}""")

        /** A single bar starts a pattern, and two of them are part of a formula. */
        private val BAR = Regex("""(?<!\|)\|(?!\|)""")

        private fun barIn(hole: String) = BAR.findAll(hole).lastOrNull()?.range?.first ?: hole.length

        /** The two parts of what is between { and }. */
        internal fun formulaIn(hole: String) = hole.substring(0, barIn(hole)).trim()
        internal fun patternIn(hole: String) = hole.drop(barIn(hole) + 1).trim().ifEmpty { null }
        private val DURATION = Regex("""(h+:)?m+:ss""")
        private val CLOCK = Regex("""HH|H|hh|h|mm|ss|a|'[^']*'|[^Hhmsa']+|.""")
    }
}

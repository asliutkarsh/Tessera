package dev.tessera.core.motion

import androidx.compose.remote.core.RcPlatformServices
import androidx.compose.remote.core.operations.Header
import androidx.compose.remote.core.operations.TextFromFloat
import androidx.compose.remote.core.operations.TimeAttribute
import androidx.compose.remote.creation.Rc
import androidx.compose.remote.creation.RemoteComposeWriter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.min

/**
 * Turns a [Motion] into a document for the animation player that is part of Android 16.
 * Everything that only depends on the time runs in the player, so nothing wakes the app while a widget moves.
 */
class MotionPainter(private val motion: Motion, private val stage: Stage) {
    private val writer = RemoteComposeWriter(
        RcPlatformServices.None, API_LEVEL,
        RemoteComposeWriter.hTag(Header.DOC_WIDTH, ceil(stage.width).toInt()),
        RemoteComposeWriter.hTag(Header.DOC_HEIGHT, ceil(stage.height).toInt()),
        RemoteComposeWriter.hTag(Header.DOC_CONTENT_DESCRIPTION, motion.name),
    )
    private val texts = Texts(stage.locale, stage.now.zone, stage.hours24)
    private val problems = mutableListOf<Problem>()
    private val taps = mutableListOf<TapArea>()
    private val missing = mutableSetOf<String>()
    private val clocks = mutableListOf<ClockText>()
    private val paths = mutableMapOf<List<Int>, Int>()
    private var drawn = 0

    /** How far the shape that is drawn now was moved by the painter itself, which its gradient must not follow. */
    private var moved: Pair<Float, Float>? = null

    /** How far the groups around the current shape are moved, or null when they are also turned, scaled or cut off. */
    private var offset: Pair<Double, Double>? = 0.0 to 0.0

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

        override fun call(name: String, arguments: List<Value>): Value? = when (name to arguments.size) {
            "date" to 1 -> Value.Text(texts.format(stage.now, text(arguments[0])))
            "date" to 2, "time" to 2 -> Value.Text(texts.date(arguments[0], text(arguments[1])))
            "until" to 1 -> until(arguments[0])
            "clock" to 1 -> clock(text(arguments[0]))
            "upper" to 1 -> Value.Text(text(arguments[0]).uppercase(stage.locale))
            "lower" to 1 -> Value.Text(text(arguments[0]).lowercase(stage.locale))
            else -> null
        }

        override fun keep(code: FloatArray): Float = writer.floatExpression(code, null)

        override fun missed(path: String) {
            missing += path
        }
    }

    private fun live(vararg code: Float) = Value.Live(code)

    private fun builtIn(name: String): Value? = when (name) {
        // Follows the clock and not the moment of drawing, so that nothing jumps when a widget is drawn again.
        "t" -> stage.still?.let(Value::Num) ?: live(Rc.Time.CONTINUOUS_SEC)
        "loop" -> Value.Num(motion.loop)
        "p" -> if (stage.still != null) Value.Num(stage.still / motion.loop % 1) else formula("fract(t / loop)")
        "enter" -> if (stage.still != null || !stage.entering) Value.Num(1.0) else formula("easeOut(age / 0.9)")
        "age" -> if (stage.still != null) Value.Num(1000.0) else live(Rc.Time.ANIMATION_TIME)
        "hour" -> if (stage.still != null) Value.Num(stage.now.hour.toDouble()) else live(Rc.Time.TIME_IN_HR)
        "minute" -> if (stage.still != null) Value.Num(stage.now.minute.toDouble()) else formula("minutes % 60")
        "minutes" -> if (stage.still != null) Value.Num(stage.now.hour * 60.0 + stage.now.minute) else live(Rc.Time.TIME_IN_MIN)
        "second" -> if (stage.still != null) Value.Num(stage.now.second + stage.still % 1) else formula("t % 60")
        "day" -> Value.Num(stage.now.dayOfMonth.toDouble())
        "month" -> Value.Num(stage.now.monthValue.toDouble())
        "year" -> Value.Num(stage.now.year.toDouble())
        "weekday" -> Value.Num(stage.now.dayOfWeek.value.toDouble())
        "time" -> clock(if (stage.hours24) "HH:mm" else "h:mm")
        "dark" -> Value.of(stage.dark)
        "width" -> Value.Num(motion.width.toDouble())
        "height" -> Value.Num(motion.height.toDouble())
        "left" -> Value.Num(-marginX.toDouble())
        "top" -> Value.Num(-marginY.toDouble())
        "right" -> Value.Num((motion.width + marginX).toDouble())
        "bottom" -> Value.Num((motion.height + marginY).toDouble())
        in motion.sources -> stage.data[name]?.let(Value::of) ?: Value.Data(JsonObject(emptyMap()))
        else -> name.removeSuffix("_shown").takeIf { it != name && it in motion.sources }?.let(::shown)
    }

    /** The value of a counter, on its way from what it was before the last tap, or from nothing when the widget appears. */
    private fun shown(counter: String): Value {
        val now = Maths(names).number(formula("$counter.value"))
        val before = stage.before[counter] ?: if (stage.entering) 0.0 else now
        if (stage.still != null || before == now) return Value.Num(now)
        return formula("mix($before, $now, easeOut(age / ${if (counter in stage.before) 0.7 else 1.4}))")
    }

    private val names = Names(null)

    private fun formula(text: String, scope: Names = names) = Formula.parse(text).evaluate(scope)

    /** Seconds until a date and time, and 0 once it has passed. */
    private fun until(value: Value): Value {
        val time = texts.time(value) ?: return Value.Missing
        val left = ChronoUnit.MILLIS.between(stage.now, time) / 1000.0
        if (stage.still != null || left <= 0) return Value.Num(left.coerceAtLeast(0.0))
        val moment = writer.addLong(time.toInstant().toEpochMilli())
        val passed = writer.timeAttribute(moment, TimeAttribute.TIME_FROM_NOW_SEC)
        return Maths(names).call("max", listOf(live(passed), Value.Num(0.0)))!!
    }

    /** A clock that the player keeps going. */
    private fun clock(pattern: String): Value {
        if (stage.still != null) return Value.Text(texts.format(stage.now, pattern))
        var id: Int? = null
        fun append(part: Int) {
            id = id?.let { writer.textMerge(it, part) } ?: part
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
                    "a" -> writer.textLookup(writer.addStringList("AM", "PM"), Maths(names).float(formula("hour >= 12 ? 1 : 0")))
                    else -> writer.addText(part.trim('\''))
                },
            )
        }
        return id?.let { Value.LiveText(it, pattern) } ?: Value.Text("")
    }

    /** A whole number with at least so many digits. */
    private fun digits(value: Value, atLeast: Int): Int = writer.createTextFromFloat(
        Maths(names).float(value), (if (atLeast > 1) atLeast else 9).toShort(), 0,
        (if (atLeast > 1) TextFromFloat.PAD_PRE_ZERO else TextFromFloat.PAD_PRE_NONE) or TextFromFloat.PAD_AFTER_NONE,
    )

    fun paint(): Drawing {
        // Fills the widget, even if the launcher makes it a little larger than it said.
        writer.setRootContentBehavior(0, ALIGN_CENTER, SIZING_SCALE, SCALE_FILL_BOUNDS)
        writer.save()
        writer.addClipPath(path(PathBuilder().apply { rectangle(0f, 0f, stage.width, stage.height, stage.corner) }.build()))
        writer.scale(scale, scale)
        writer.translate(marginX, marginY)

        val root = Fields(motion.root, "", names)
        root.known("name", "size", "loop", "data", "let", "background", "draw", "taps", "description", "version", "author")
        attempt("let") {
            (motion.root["let"] as? JsonObject)?.forEach { (name, value) -> attempt("let.$name") { names[name] = root.value(value) } }
        }
        attempt("background") {
            motion.root["background"]?.let { fill ->
                val whole = Box(-marginX - 1, -marginY - 1, motion.width + marginX + 1, motion.height + marginY + 1)
                if (paint(root, fill, 1.0, isStroke = false)) writer.drawRect(whole.left, whole.top, whole.right, whole.bottom)
            }
        }
        val draw = motion.root["draw"] as? JsonArray
        if (draw == null) problems += Problem("draw", "Expected a list of things to draw")
        draw?.forEachIndexed { i, element -> draw(element, "draw[$i]", names, Value.Num(1.0)) }
        writer.restore()
        attempt("taps") { taps(root) }

        val bytes = writer.encodeToByteArray()
        if (bytes.size > MAX_BYTES) problems += Problem("", "This drawing is too large (${bytes.size / 1024} KB of at most ${MAX_BYTES / 1024} KB). Use fewer or simpler shapes")
        return Drawing(bytes, taps, problems.distinct(), missing, clocks)
    }

    private data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

    private inline fun attempt(where: String, block: () -> Unit) {
        try {
            block()
        } catch (e: FormulaException) {
            problems += Problem(where, e.message.orEmpty())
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
            throw if (e.message.orEmpty().startsWith("In \"")) e else FormulaException("In \"$key\": ${e.message}")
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
            val around = offset
            if (moves) writer.save()
            try {
                if (moves) move(fields)
                shape(fields, visible)
            } finally {
                if (moves) writer.restore()
                offset = around
            }
        }
    }

    private fun move(fields: Fields) {
        val translate = fields.list("translate")
        offset = offset?.takeIf { listOf("rotate", "scale", "clip").none { it in fields } }?.let { (x, y) ->
            // Something that floats around is taken to be where it floats around.
            fun by(i: Int) = (translate.getOrNull(i) as? Value.Num)?.value ?: 0.0
            x + by(0) to y + by(1)
        }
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
            "circle", "ellipse", "arc" -> listOf(fields.value("cx", 0.0), fields.value("cy", 0.0))
            "rect", "line_chart" -> listOf(plus("x", "width"), plus("y", "height"))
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
            "path" -> return writer.addClipPath(path(SvgPath.parse(words(shape.text("d").orEmpty(), fields.names))))
            else -> throw FormulaException("\"clip\" is a path, a circle or a rect")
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
                val from = path(SvgPath.parse(words(fields.text("d").orEmpty(), fields.names)))
                val to = fields.text("to")?.let { SvgPath.parse(words(it, fields.names)) }
                drawPath(fields, opacity, from, to?.let(::path))
            }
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
            while (at < x + width + length) {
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
        writer.save()
        if (isNarrow) writer.clipRect(x, -FAR, x + width, FAR)
        val shift = fields.calculate("(speed * t + shift) % length", "speed" to fields.value("speed", 20.0), "shift" to fields.value("shift", 0.0), "length" to Value.Num(length.toDouble()))
        val y = fields.float("y", 0.0)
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
        if (stage.clocksApart && content is Value.LiveText && content.clock != null) {
            val clock = clockText(fields, content.clock, opacity, share, size, weight, font)
            if (clock != null) return run { clocks += clock }
        }
        val rows: List<Int> = when (content) {
            is Value.LiveText -> listOf(content.id)
            is Value.Text -> {
                if (content.value.isBlank()) return
                var rows = content.value.split('\n')
                if (maxWidth != null && size is Value.Num) {
                    val fit = Fit(stage.ruler, weight, font, italic)
                    val fitted = fit.into(content.value, size.value.toFloat(), maxWidth, lines)
                    rows = fitted.lines
                    shownSize = Value.Num(fitted.size.toDouble())
                }
                static = rows
                rows.map(writer::addText)
            }
            else -> return
        }
        if (!paint(fields, fields.json["fill"] ?: JsonPrimitive("#ffffff"), opacity, isStroke = false)) return
        writer.rcPaint.setTextSize(fields.maths.float(shownSize)).setTypeface(font.number, weight, italic).commit()
        val step = fields.calculate("size * lineHeight", "size" to shownSize, "lineHeight" to fields.value("lineHeight", 1.25))
        val x = fields.value("x", 0.0)
        val y = fields.value("y", 0.0)
        val drop = drop(fields)
        rows.forEachIndexed { i, id ->
            val baseline = fields.calculate("y + size * drop + step * i", "y" to y, "size" to shownSize, "drop" to Value.Num(drop), "step" to Value.of(step), "i" to Value.Num(i.toDouble()))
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

    /** Null when this one moves in a way that only a drawing can. */
    private fun clockText(fields: Fields, pattern: String, opacity: Value, share: Double, size: Value, weight: Int, font: Font): ClockText? {
        val (dx, dy) = offset ?: return null
        val x = fields.value("x", 0.0)
        val y = fields.value("y", 0.0)
        if (opacity !is Value.Num || size !is Value.Num || x !is Value.Num || y !is Value.Num) return null
        val color = when (val fill = fields.json["fill"]) {
            null, JsonNull -> 0xFFFFFFFF.toInt()
            is JsonObject -> Fields(fill, "${fields.where}.fill", fields.names).let { colors(it, if ("mix" in it) "mix" else "colors") }.let {
                Colors.mix(it.first(), it.last(), 0.5)
            }
            else -> Colors.parse(words((fill as? JsonPrimitive)?.contentOrNull.orEmpty(), fields.names), stage.palette)
        }
        return ClockText(
            pattern,
            x = ((x.value + dx + marginX) * scale).toFloat(),
            baseline = ((y.value + dy + size.value * drop(fields) + marginY) * scale).toFloat(),
            anchor = ClockText.Anchor.entries[(share * 2).toInt()],
            size = (size.value * scale).toFloat(),
            weight, font, Colors.fade(color, opacity.value.coerceIn(0.0, 1.0).toFloat()),
        )
    }

    /** How far below y the text stands, as a part of its size. A row of digits is about 0.72 of it high, in the fonts of Android. */
    private fun drop(fields: Fields): Double = when (fields.text("valign")) {
        null, "baseline" -> 0.0
        "middle", "center" -> 0.36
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

    /** Sets the paint for one shape. False when there is nothing to see. */
    private fun paint(fields: Fields, spec: JsonElement, opacity: Value, isStroke: Boolean): Boolean {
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
                val gradient = Fields(spec, "${fields.where}.fill", fields.names)
                if ("mix" in gradient) {
                    gradient.known("mix", "by")
                    val (from, to) = colors(gradient, "mix").takeIf { it.size == 2 } ?: throw FormulaException("\"mix\" takes two colours")
                    val by = gradient.value("by", 0.0)
                    if (by is Value.Live) {
                        val id = writer.addColorExpression(from, to, gradient.calculate("clamp(by, 0, 1)", "by" to by))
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
        if (colors.size < 2) throw FormulaException("A gradient needs at least two \"colors\"")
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

    private fun path(data: FloatArray): Int = paths.getOrPut(data.map(Float::toRawBits)) { writer.addPathData(data) }

    /** Text in which everything between { } is known now. */
    private fun words(text: String, scope: Names): String = when (val written = written(text, scope)) {
        is Value.Text -> written.value
        else -> throw FormulaException("This cannot change with time")
    }

    private fun text(value: Value): String = when (value) {
        is Value.Text -> value.value
        is Value.Num -> texts.number(value.value, null)
        Value.Missing -> Texts.MISSING
        is Value.Data -> throw FormulaException("This is a list or an object, not text")
        is Value.Live, is Value.LiveText -> throw FormulaException("This cannot change with time")
    }

    /** Fills in `{formula}` and `{formula|pattern}`. The player puts the text together if any of it changes with time. */
    private fun written(text: String, scope: Names): Value {
        val parts = mutableListOf<Value>()
        var at = 0
        HOLE.findAll(text).forEach { hole ->
            if (hole.range.first > at) parts += Value.Text(text.substring(at, hole.range.first))
            at = hole.range.last + 1
            parts += filled(hole.groupValues[1], scope)
        }
        if (at < text.length) parts += Value.Text(text.substring(at))
        if (parts.none { it is Value.LiveText }) return Value.Text(parts.joinToString("") { (it as Value.Text).value })
        val clock = parts.map { if (it is Value.LiveText) it.clock else (it as Value.Text).value.let { text -> "'${text.replace("'", "''")}'" } }
        return Value.LiveText(
            parts.map { if (it is Value.LiveText) it.id else writer.addText((it as Value.Text).value) }.reduce(writer::textMerge),
            if (null in clock) null else clock.joinToString(""),
        )
    }

    private fun filled(hole: String, scope: Names): Value {
        // A single bar starts a pattern, and two of them are part of a formula.
        val bar = Regex("""(?<!\|)\|(?!\|)""").findAll(hole).lastOrNull()?.range?.first
        val pattern = bar?.let { hole.substring(it + 1).trim() }?.ifEmpty { null }
        val value = formula(if (bar == null) hole else hole.substring(0, bar), scope)
        return when {
            value is Value.LiveText -> value
            value is Value.Live -> {
                val decimals = pattern?.substringAfter('.', "")?.length ?: 0
                val whole = pattern?.substringBefore('.')?.count { it == '0' } ?: 1
                if (decimals == 0) return Value.LiveText(digits(Maths(scope).call("round", listOf(value))!!, whole))
                Value.LiveText(writer.createTextFromFloat(Maths(scope).float(value), 9, decimals.toShort(), TextFromFloat.PAD_PRE_NONE or TextFromFloat.PAD_AFTER_ZERO))
            }
            pattern != null && Texts.isDate(pattern) -> Value.Text(texts.date(value, pattern))
            pattern != null && value != Value.Missing -> try {
                Value.Text(texts.number(Maths(scope).number(value), pattern))
            } catch (e: IllegalArgumentException) {
                throw FormulaException("\"$pattern\" is not a pattern for numbers. Use one such as 0, 0.0 or #,##0")
            }
            else -> Value.Text(text(value))
        }
    }

    private fun taps(root: Fields) {
        val list = motion.root["taps"] as? JsonArray ?: return
        list.forEachIndexed { i, json ->
            attempt("taps[$i]") {
                val fields = Fields(json as? JsonObject ?: throw FormulaException("Expected an object with \"do\""), "taps[$i]", root.names)
                fields.known("area", "do", "label")
                val area = fields.list("area").map { fields.maths.number(it).toFloat() }
                if (area.isNotEmpty() && area.size != 4) throw FormulaException("\"area\" is [x, y, width, height]")
                val x = area.getOrElse(0) { -marginX }
                val y = area.getOrElse(1) { -marginY }
                fun across(at: Float) = ((at + marginX) * scale / stage.width).coerceIn(0f, 1f)
                fun down(at: Float) = ((at + marginY) * scale / stage.height).coerceIn(0f, 1f)
                val found = TapArea(
                    across(x), down(y),
                    across(x + area.getOrElse(2) { motion.width + 2 * marginX }), down(y + area.getOrElse(3) { motion.height + 2 * marginY }),
                    tap(words(fields.text("do") ?: throw FormulaException("\"do\" is missing"), fields.names)),
                    fields.text("label")?.let { words(it, fields.names) } ?: motion.name,
                )
                taps += found
            }
        }
    }

    private fun tap(text: String): Tap {
        val parts = text.split(':', limit = 2)
        fun counter(name: String) = name.takeIf { motion.sources[it] is dev.tessera.core.CounterSource }
            ?: throw FormulaException("There is no counter called \"$name\" in \"data\"")
        return when {
            text == "refresh" -> Tap.Refresh
            text.startsWith("https://") -> Tap.Open(text)
            parts[0] == "reset" && parts.size == 2 -> Tap.Reset(counter(parts[1]))
            parts[0] == "add" && parts.size == 2 -> {
                val amount = parts[1].substringAfter(':', "1").toDoubleOrNull()?.takeIf { it.isFinite() && it != 0.0 }
                Tap.Add(counter(parts[1].substringBefore(':')), amount ?: throw FormulaException("\"$text\" does not say how much to add"))
            }
            else -> throw FormulaException("\"do\" is add:name, add:name:-1, reset:name, refresh or an https:// address")
        }
    }

    private companion object {
        /** The version of the player in Android 16. */
        const val API_LEVEL = 6
        const val ALIGN_CENTER = 0x22
        const val SIZING_SCALE = 2
        const val SCALE_FILL_BOUNDS = 6
        const val SOURCE_OVER = 3
        const val FAR = 10_000f
        const val RULER_SIZE = 100f
        const val MEASURE_ALWAYS = 4
        const val LOW_LETTERS = "gjpqy()"

        /** Widgets travel to the launcher in one message, which holds less than 1 MB. */
        const val MAX_BYTES = 300 * 1024
        const val MAX_SHAPES = 700
        const val MAX_REPEAT = 200
        const val MAX_POINTS = 120

        val GROUP = arrayOf("type", "id", "comment", "if", "opacity", "translate", "rotate", "scale", "pivot", "clip")
        val COMMON = GROUP + arrayOf("fill", "stroke", "strokeWidth", "cap", "join", "blend")
        val MOVES = listOf("translate", "rotate", "scale", "clip")
        const val TYPES = "rect, circle, ellipse, arc, line, path, wave, text, chart, group and repeat"
        val BLENDS = mapOf("normal" to SOURCE_OVER, "add" to 12, "screen" to 14, "overlay" to 15, "multiply" to 24, "softlight" to 21)
        val HOLE = Regex("""\{([^{}]*)\}""")
        val CLOCK = Regex("""HH|H|hh|h|mm|ss|a|'[^']*'|[^Hhmsa']+|.""")
    }
}

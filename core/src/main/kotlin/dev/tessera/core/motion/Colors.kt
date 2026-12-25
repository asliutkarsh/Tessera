package dev.tessera.core.motion

/** Colours as they are written in CSS, and `@name` for one that follows the wallpaper. */
object Colors {
    private val NAMES = mapOf(
        "transparent" to 0, "white" to -1, "black" to 0xFF000000.toInt(), "red" to 0xFFFF0000.toInt(), "green" to 0xFF008000.toInt(),
        "blue" to 0xFF0000FF.toInt(), "yellow" to 0xFFFFFF00.toInt(), "orange" to 0xFFFFA500.toInt(), "gray" to 0xFF808080.toInt(),
        "grey" to 0xFF808080.toInt(), "gold" to 0xFFFFD700.toInt(), "pink" to 0xFFFFC0CB.toInt(), "purple" to 0xFF800080.toInt(),
    )

    /** What `@name` means when the phone has no colours of its own. */
    internal val PALETTE = mapOf(
        "primary" to 0xFF5B5BD6.toInt(), "primarySoft" to 0xFFD9D9FF.toInt(), "primaryDeep" to 0xFF23235C.toInt(),
        "second" to 0xFF6E6A86.toInt(), "secondSoft" to 0xFFE4E0F4.toInt(), "secondDeep" to 0xFF2B283D.toInt(),
        "third" to 0xFFD0608D.toInt(), "thirdSoft" to 0xFFFFD8E6.toInt(), "thirdDeep" to 0xFF50142F.toInt(),
        "paper" to 0xFFFAF8FF.toInt(), "ink" to 0xFF1B1A22.toInt(),
    )

    /** The shades of each colour, from light to dark, as Android numbers them: `@primary200`. */
    val TONES = listOf(10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900)

    /** What the shades are when the phone has none of its own. */
    private val SHADES = mapOf(
        "primary" to listOf(0xFBFCFF, 0xEDF0FF, 0xDBE1FF, 0xB4C5FE, 0x87A9FF, 0x628FEA, 0x4275CD, 0x195DB2, 0x01468B, 0x003063, 0x001B3E),
        "second" to listOf(0xFBFCFF, 0xEDF0FF, 0xDBE1FF, 0xBEC5E5, 0xA3AAC9, 0x8890AE, 0x6E7693, 0x565D79, 0x3E4660, 0x273048, 0x101B32),
        "third" to listOf(0xFEFBFF, 0xFDEBFF, 0xFAD7FF, 0xE7B6EE, 0xCA9BD1, 0xAF81B6, 0x94689B, 0x794F81, 0x603767, 0x47214F, 0x300A38),
        "neutral" to listOf(0xFBFCFF, 0xEEF0FA, 0xE0E2EC, 0xC4C6CF, 0xA9ABB4, 0x8E9099, 0x75777F, 0x5C5E66, 0x45464E, 0x2E3037, 0x1A1B22),
    ).flatMap { (name, shades) -> shades.mapIndexed { i, shade -> "$name${TONES[i]}" to (shade or 0xFF000000.toInt()) } }.toMap()

    /** Much longer than any colour. */
    private const val MAX_LENGTH = 100
    private val FUNCTION = Regex("""rgba?\(\s*([\d.]+)\s*[, ]\s*([\d.]+)\s*[, ]\s*([\d.]+)\s*(?:[,/]\s*([\d.]+%?)\s*)?\)""")

    internal fun parse(text: String, palette: Map<String, Int>): Int {
        val value = text.trim()
        if (value.startsWith("@")) {
            // `@primary/40` is that colour at 40 percent.
            val name = value.drop(1).substringBefore('/')
            val color = palette[name] ?: PALETTE[name] ?: SHADES[name]
                ?: fail(value, "The wallpaper colours are ${PALETTE.keys.joinToString(" ") { "@$it" }}, and shades such as @primary200, @second50 and @neutral900")
            val share = if ('/' in value) value.substringAfter('/').toFloatOrNull() ?: fail(value) else 100f
            return fade(color, share / 100)
        }
        if (value.startsWith("#")) {
            val digits = value.drop(1)
            val full = if (digits.length in 3..4) digits.map { "$it$it" }.joinToString("") else digits
            val number = full.toLongOrNull(16)
            if (number == null || full.first() in "+-") fail(value)
            return when (full.length) {
                6 -> (number or 0xFF000000L).toInt()
                // CSS writes the opacity last, and the player wants it first.
                8 -> ((number shr 8) or ((number and 0xFF) shl 24)).toInt()
                else -> fail(value)
            }
        }
        FUNCTION.matchEntire(value.take(MAX_LENGTH))?.destructured?.let { (red, green, blue, opacity) ->
            fun number(text: String) = text.toFloatOrNull() ?: fail(value)
            val alpha = if (opacity.isEmpty()) 1f else if (opacity.endsWith("%")) number(opacity.dropLast(1)) / 100 else number(opacity)
            fun part(text: String) = number(text).toInt().coerceIn(0, 255)
            return ((alpha * 255).toInt().coerceIn(0, 255) shl 24) or (part(red) shl 16) or (part(green) shl 8) or part(blue)
        }
        return NAMES[value.lowercase()] ?: fail(value)
    }

    internal fun fade(color: Int, by: Float): Int = (((color ushr 24) * by.coerceIn(0f, 1f)).toInt() shl 24) or (color and 0xFFFFFF)

    internal fun mix(from: Int, to: Int, by: Double): Int = intArrayOf(24, 16, 8, 0).fold(0) { all, shift ->
        val a = (from ushr shift) and 0xFF
        val b = (to ushr shift) and 0xFF
        all or ((a + (b - a) * by.coerceIn(0.0, 1.0)).toInt() shl shift)
    }

    private fun fail(value: String, hint: String = "Write colours as #RRGGBB, #RRGGBBAA or rgba(r, g, b, a)"): Nothing =
        throw FormulaException("\"${value.take(30)}\" is not a colour. $hint")
}

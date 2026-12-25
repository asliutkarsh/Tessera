package dev.tessera.core.motion

/** Plain signs for buttons and tools, by name. They are Material Symbols by Google, under the Apache License 2.0. */
object Icons {
    /** They are drawn on a square of so many units. */
    const val GRID = 24f

    private val paths: Map<String, String> by lazy {
        checkNotNull(Icons::class.java.getResourceAsStream("/dev/tessera/core/motion/icons.txt")).bufferedReader().useLines { lines ->
            lines.filter(String::isNotBlank).associate { it.substringBefore(' ') to it.substringAfter(' ') }
        }
    }

    val names: Set<String> get() = paths.keys

    /** The outline of one, as in SVG. */
    fun path(name: String): String = paths.getValue(name)

    internal fun find(name: String): FloatArray? = paths[name]?.let(SvgPath::parse)
}

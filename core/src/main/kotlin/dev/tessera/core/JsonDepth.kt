package dev.tessera.core

/** Far more than any API uses. */
private const val MAX_LEVELS = 100

/**
 * Whether [json] should not even be parsed. The parser, and everything that walks what it returns, needs some stack for
 * every level, so a few thousand opening brackets in a row would crash the app.
 */
internal fun isNestedTooDeep(json: String): Boolean {
    var levels = 0
    var isQuoted = false
    var i = 0
    while (i < json.length) {
        when (json[i]) {
            '\\' -> i++
            '"' -> isQuoted = !isQuoted
            '[', '{' -> if (!isQuoted && ++levels > MAX_LEVELS) return true
            ']', '}' -> if (!isQuoted) levels--
        }
        i++
    }
    return false
}

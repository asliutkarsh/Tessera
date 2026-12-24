package dev.tessera.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.MissingFieldException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json

data class Issue(val message: String, val path: String? = null, val line: Int? = null, val isError: Boolean = true) {
    override fun toString() = buildString {
        line?.let { append("Line $it: ") }
        append(message)
        path?.let { append(" ($it)") }
    }
}

sealed interface ParseResult {
    data class Valid(val template: WidgetTemplate, val warnings: List<Issue>) : ParseResult
    data class Invalid(val errors: List<Issue>) : ParseResult
}

object TemplateParser {
    /** Far more than a template needs, and little enough for Android to keep a draft while the app is away. */
    const val MAX_LENGTH = 64 * 1024

    /** Unknown keys are errors on purpose: a typo should be pointed out, not silently dropped. */
    @OptIn(ExperimentalSerializationApi::class)
    internal val json = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    fun parse(text: String): ParseResult {
        if (text.isBlank()) return ParseResult.Invalid(listOf(Issue("The template is empty")))
        if (text.length > MAX_LENGTH) return ParseResult.Invalid(listOf(Issue("The template is over ${MAX_LENGTH / 1024} KB")))
        if (isNestedTooDeep(text)) return ParseResult.Invalid(listOf(Issue("The template has too many brackets inside each other")))
        val template = try {
            json.decodeFromString<WidgetTemplate>(text)
        } catch (e: SerializationException) {
            return ParseResult.Invalid(listOf(explain(e, text)))
        } catch (e: IllegalArgumentException) {
            return ParseResult.Invalid(listOf(explain(e, text)))
        }
        val locator = JsonLocator(text)
        val issues = TemplateValidator.validate(template).map { issue ->
            issue.copy(line = issue.path?.let(locator::line))
        }
        val (errors, warnings) = issues.partition { it.isError }
        return if (errors.isEmpty()) ParseResult.Valid(template, warnings) else ParseResult.Invalid(errors)
    }

    fun encode(template: WidgetTemplate): String = json.encodeToString(WidgetTemplate.serializer(), template)

    private val OFFSET = Regex("""at offset (\d+)""")
    private val PATH = Regex("""at path:? \$\.?([^\s,:]*)""")
    private val PATH_KEY = Regex("""\['([^']*)'\]""")
    private val UNKNOWN_KEY = Regex("""unknown key '([^']+)'""", RegexOption.IGNORE_CASE)
    private val UNKNOWN_TYPE = Regex("""subclass '([^']+)'""")
    private val UNKNOWN_ENUM = Regex("""(\S+) does not contain element with name '([^']+)'""")

    private val ENUMS = listOf(
        ThemeMode.serializer(), FontChoice.serializer(), WeightChoice.serializer(),
        Units.serializer(), CounterReset.serializer(), ChartKind.serializer(),
    ).associate { it.descriptor.serialName to it.descriptor.elementNames }

    private val WRONG_KINDS = listOf(
        Regex("""Failed to parse type '\w+' for input '(.*)'""") to "\"$1\" is not a number",
        Regex("""Unexpected symbol '.' in numeric literal.*""") to "This has to be a whole number",
        Regex("""Unexpected special floating-point value.*""") to "This number is too large",
        Regex("""Expected start of the object .*""") to "This has to be an object, in { }",
        Regex("""Expected start of the array .*""") to "This has to be a list, in [ ]",
        Regex("""Expected (quotation mark|beginning of the string).*""") to "This has to be a text, in quotes",
    )

    /** Library messages describe serializers. Authors need to know what to change, and where. */
    @OptIn(ExperimentalSerializationApi::class)
    private fun explain(error: Exception, text: String): Issue {
        val raw = error.message.orEmpty()
        val path = PATH.find(raw)?.groupValues?.get(1)?.replace(PATH_KEY, ".$1")?.ifEmpty { null }
        fun lineOfQuoted(name: String) = text.indexOf("\"$name\"").takeIf { it >= 0 }?.let { JsonLocator.lineAt(text, it) }

        if (error is MissingFieldException) {
            val fields = error.missingFields.joinToString { "\"$it\"" }
            return Issue("Missing $fields", path, path?.let { JsonLocator(text).line(it) })
        }
        UNKNOWN_KEY.find(raw)?.let {
            val key = it.groupValues[1]
            return Issue("Unknown key \"$key\"", path, lineOfQuoted(key))
        }
        UNKNOWN_TYPE.find(raw)?.let {
            val type = it.groupValues[1]
            val known = when {
                path.orEmpty().startsWith("sources") -> Source.serializer()
                path == "layout" -> Layout.serializer()
                else -> Card.serializer()
            }.descriptor.getElementDescriptor(1).elementNames
            return Issue("Unknown type \"$type\". Use ${known.joinToString()}", path, lineOfQuoted(type))
        }
        UNKNOWN_ENUM.find(raw)?.let {
            val (enum, value) = it.destructured
            val known = ENUMS[enum]?.let { names -> ". Use ${names.joinToString()}" }.orEmpty()
            return Issue("Unknown value \"$value\"$known", path, lineOfQuoted(value))
        }
        if (raw.contains("class discriminator", ignoreCase = true)) {
            return Issue("A layout or source is missing its \"type\"", path, path?.let { JsonLocator(text).line(it) })
        }
        val line = OFFSET.find(raw)?.let { JsonLocator.lineAt(text, it.groupValues[1].toInt()) }
        val reason = raw.lineSequence().first()
            .replace(Regex("""^Unexpected JSON token at offset \d+:\s*"""), "")
            .replace(Regex("""\s*at path:? .*$"""), "")
            .let { WRONG_KINDS.fold(it) { reason, (pattern, words) -> reason.replace(pattern, words) } }
        return Issue(reason.ifBlank { "This is not valid JSON" }, path, line)
    }
}

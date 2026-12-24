package dev.tessera.core.ai

import dev.tessera.core.ParseResult
import dev.tessera.core.RestSource
import dev.tessera.core.TemplateParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import java.util.UUID

/** A response that shows the model what an address sends. */
data class ApiExample(val url: String, val json: String)

sealed interface WriteResult {
    data class Ready(val json: String) : WriteResult
    data class Failed(val message: String, val link: String? = null) : WriteResult
}

/** Has a widget written, and mistakes in it corrected, until the template is valid. */
class WidgetWriter(private val ai: AiClient) {
    enum class Step { WRITING, FIXING }

    /** [current] is the template to change, or null to start a new one. Keys in it are not sent. */
    suspend fun write(
        connection: AiConnection,
        request: String,
        current: String? = null,
        examples: List<ApiExample> = emptyList(),
        onStep: (Step) -> Unit = {},
    ): WriteResult {
        val hidden = current?.let {
            HiddenKeys.inTemplate(it) ?: return WriteResult.Failed("The JSON of this widget has a mistake. Correct it in the editor first, then ask again.")
        }
        // A response can be megabytes long, and this may be called on the main thread.
        val task = withContext(Dispatchers.Default) { Prompt.task(request, hidden, examples) }
        val conversation = UUID.randomUUID().toString()
        var message = task
        onStep(Step.WRITING)
        repeat(1 + MAX_REPAIRS) { attempt ->
            if (attempt > 0) onStep(Step.FIXING)
            val answer = try {
                ai.ask(connection, Prompt.SYSTEM, message, conversation)
            } catch (e: AiException) {
                return WriteResult.Failed(e.message.orEmpty(), e.link)
            }
            val json = extractJson(answer)
            val problems = if (json == null) listOf("There was no JSON object in the answer") else problems(json)
            if (json != null && problems.isEmpty()) {
                return WriteResult.Ready(readable(if (current == null) json else HiddenKeys.restore(json, current)))
            }
            message = Prompt.repair(task, json ?: answer, problems)
        }
        return WriteResult.Failed("The model could not write this widget without mistakes. Describe it more simply, or pick another model.")
    }

    private fun problems(json: String): List<String> = when (val result = TemplateParser.parse(json)) {
        is ParseResult.Invalid -> result.errors.map { it.toString() }
        // The preview shows the sample before anything is downloaded. Without one it would be all dashes.
        is ParseResult.Valid -> result.template.sources
            .filterValues { it is RestSource && it.sample == null }
            .keys.map { "The source \"$it\" has no \"sample\". Add a small realistic response (sources.$it)" }
    }

    /** Some models send everything on one line, which nobody can edit. */
    private fun readable(json: String): String =
        if ('\n' in json) json else TemplateParser.json.encodeToString(JsonElement.serializer(), TemplateParser.json.parseToJsonElement(json))

    companion object {
        private const val MAX_REPAIRS = 2

        /** The whole job as one text, to paste into any other AI app. A [current] template that is not valid JSON is left out. */
        fun prompt(request: String, current: String? = null, examples: List<ApiExample> = emptyList()): String =
            Prompt.SYSTEM + "\n\n# Your task\n" + Prompt.task(request, current?.let(HiddenKeys::inTemplate), examples)

        /**
         * Finds the template in an answer that may have words or code fences around it. [current] is the template that
         * was given to [prompt], so that the keys which were hidden there can be put back.
         */
        fun extractJson(answer: String, current: String? = null): String? {
            val json = findObject(answer, key = "layout")
            return if (json == null || current == null) json else HiddenKeys.restore(json, current)
        }
    }
}

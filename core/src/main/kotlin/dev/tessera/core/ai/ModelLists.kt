package dev.tessera.core.ai

import kotlinx.serialization.json.JsonElement

/** Turns each provider's list into models that can write a widget. */
internal object ModelLists {
    /** Free models are left out, because OpenCode refuses them to every app but its own. */
    fun openCode(answer: JsonElement?): List<AiModel> = answer.chatModels().mapNotNull { model ->
        val price = model.at("cost").at("text")
        val input = price.at("input").at("price").string
        val output = price.at("output").at("price").string
        val isFree = listOf(input, output).all { it?.toDoubleOrNull() == 0.0 }
        if (isFree) null else model.toAiModel(if (input == null || output == null) null else "$$input in, $$output out per million tokens")
    }

    /** Models that train on what they are sent are left out. */
    fun openCodeGo(answer: JsonElement?): List<AiModel> = answer.chatModels()
        .filterNot { it.at("go").at("training").string == "true" }
        .mapNotNull { model ->
            model.toAiModel(if (model.at("go").at("limited_regions").string == "true") "Not available in every country" else null)
        }

    private fun JsonElement?.chatModels() = at("data").items
        .filter { it.at("type").string == "chat" }
        .sortedByDescending { it.at("release_date").string.orEmpty() }

    private fun JsonElement.toAiModel(note: String?): AiModel? {
        val id = at("id").string ?: return null
        val canLook = at("modalities").at("input").items.takeIf { it.isNotEmpty() }?.any { it.string.orEmpty().startsWith("image") }
        return AiModel(id, at("name").string ?: id, listOfNotNull(note, "Cannot look at pictures".takeIf { canLook == false }).joinToString(". ").ifEmpty { null }, canLook)
    }

    /** Google says which models can generate content, but not that some of them only make pictures or sound. */
    private val GEMINI_WITHOUT_TEXT = Regex("image|banana|tts|audio|live|transcribe|embedding|omni|decision|robotics|computer-use")

    /** Names such as `gemini-flash-latest`, which always mean a current model, come first. */
    fun gemini(answer: JsonElement?): List<AiModel> = answer.at("models").items.mapNotNull { model ->
        val id = model.at("name").string?.removePrefix("models/") ?: return@mapNotNull null
        val writes = model.at("supportedGenerationMethods").items.any { it.string == "generateContent" }
        if (!writes || GEMINI_WITHOUT_TEXT in id) null else AiModel(id, model.at("displayName").string ?: id)
    }.sortedByDescending { it.id.endsWith("-latest") }

    fun anthropic(answer: JsonElement?): List<AiModel> = answer.at("data").items.mapNotNull { model ->
        val id = model.at("id").string ?: return@mapNotNull null
        AiModel(id, model.at("display_name").string ?: id)
    }

    /** A plan's list has its own shape, and an order chosen by OpenAI. */
    fun chatGpt(answer: JsonElement?): List<AiModel> = answer.at("models").items
        .filter { it.at("visibility").string == "list" }
        .mapNotNull { model -> model.at("slug").string?.let { AiModel(it, model.at("display_name").string ?: it) } }

    private val OPENAI_CHAT = Regex("(gpt-|chat-|o\\d).*")
    private val OPENAI_OTHER = Regex("audio|image|live|realtime|transcribe|tts|whisper|instruct|search|-\\d{4}-\\d{2}-\\d{2}$")

    /** OpenAI lists everything it has by name only. Dated versions repeat a model that is there without a date. */
    fun openAi(answer: JsonElement?): List<AiModel> = answer.at("data").items
        .sortedByDescending { it.at("created").string?.toLongOrNull() ?: 0 }
        .mapNotNull { it.at("id").string }
        .filter { it.matches(OPENAI_CHAT) && OPENAI_OTHER !in it }
        .map { AiModel(it, it) }
}

package dev.tessera.core.ai

enum class AiProvider(val title: String) {
    OPENCODE_GO("OpenCode Go"),
    OPENCODE("OpenCode pay as you go"),
    GEMINI("Gemini"),
    ANTHROPIC("Anthropic"),
    AZURE("Azure Foundry"),
    CHATGPT("ChatGPT plan"),
    OPENAI("OpenAI API key"),
}

/**
 * [credential] is an API key, or for [AiProvider.CHATGPT] an encoded [ChatGptSession].
 * [endpoint] is only used by Azure, where every customer has their own address.
 */
data class AiConnection(
    val provider: AiProvider,
    val credential: String,
    val model: String,
    val endpoint: String = "",
) {
    override fun toString() = "AiConnection($provider, $model)"
}

/** [note] is a short remark such as "may train on your prompts", or null. So is [canLook], where nobody says whether it takes pictures. */
data class AiModel(val id: String, val name: String, val note: String? = null, val canLook: Boolean? = null)

/** [link] is a page where the user can sort the problem out, such as their usage settings. */
class AiException(message: String, val link: String? = null) : Exception(message)

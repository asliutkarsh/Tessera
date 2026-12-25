package dev.tessera.core.ai

import kotlinx.serialization.json.JsonElement

/** What a provider answered instead of a result. */
internal class Rejection(
    /** 0 when the request was accepted first and failed later, inside a stream. */
    val status: Int,
    /** Every machine-readable word in the answer, because each provider puts it somewhere else. */
    val codes: Set<String>,
    val message: String?,
    val parameter: String?,
) {
    companion object {
        fun read(status: Int, body: JsonElement?): Rejection {
            val error = body.at("error")
            val details = error.at("details")
            val codes = listOf(
                error, error.at("code"), error.at("type"), error.at("status"),
                body.at("code"), details.at("error_code"),
            ) + details.items.map { it.at("reason") }
            return Rejection(
                status = status,
                codes = codes.mapNotNull { it.string }.toSet(),
                message = error.at("message").string ?: body.at("message").string ?: body.at("detail").string,
                parameter = error.at("param").string ?: body.at("param").string,
            )
        }
    }
}

/**
 * What providers say when a model cannot look at a picture. Hardly any of them has a code for it, and nobody says anything
 * like this about a request without a picture.
 */
private val CANNOT_LOOK = listOf(
    // "does not support image input", "Image input modality is not enabled", "image_url is only supported by certain models"
    Regex("""(not|n't|only|\bno\b)\b.*\b(support|enabled|accept).*(image|vision|multimodal|modalit)"""),
    Regex("""(image|vision|multimodal|modalit).*(not|n't|only)\b.*\b(support|enabled|accept|available)"""),
    // What a model that only knows texts makes of the request.
    Regex("""(unknown variant|unsupported|invalid)\b.*(image_url|input_image|content type)"""),
    Regex("""content\b.*\b(must be|should be|expected).*\bstring"""),
    Regex("""at most 0 image|not a multimodal model"""),
)

private const val CHATGPT_USAGE = "https://chatgpt.com/settings/usage"

/** The name to use in a sentence. */
internal val AiProvider.company: String
    get() = when (this) {
        AiProvider.OPENCODE_GO, AiProvider.OPENCODE -> "OpenCode"
        AiProvider.GEMINI -> "Gemini"
        AiProvider.ANTHROPIC -> "Anthropic"
        AiProvider.AZURE -> "Azure"
        AiProvider.CHATGPT -> "ChatGPT"
        AiProvider.OPENAI -> "OpenAI"
    }

internal fun explain(connection: AiConnection, rejection: Rejection): AiException {
    val provider = connection.provider
    val company = provider.company
    val status = rejection.status
    fun has(vararg codes: String) = codes.any(rejection.codes::contains)

    // The provider's own words help when ours cannot, but they must not repeat the key.
    val reason = rejection.message.orEmpty()
        .let { if (connection.credential.isBlank()) it else it.replace(connection.credential.trim(), "…") }
        .replace(Regex("\\s+"), " ").trim()
        .let { if (it.length > 240) it.take(240) + "…" else it }

    return when {
        status == 413 || has("context_length_exceeded", "request_too_large") ->
            AiException("This is more than the model can read. Use a shorter description or fewer examples.")
        has("content_filter", "content_policy_violation", "invalid_prompt") -> refused(company)
        status == 402 || has("insufficient_quota", "billing_error", "enforced_spend_limit_reached") ->
            AiException("There is no credit left at $company, or a spending limit was reached.", AiClient.keyPage(provider))

        cannotLook(connection.model, rejection) -> AiException(CANNOT_LOOK_TEXT)

        status == 401 || has("API_KEY_INVALID", "invalid_api_key", "authentication_error") ->
            if (provider == AiProvider.CHATGPT) AiException("ChatGPT no longer accepts this sign-in. Sign in again.")
            else AiException("$company did not accept the key. Check it, or make a new one.", AiClient.keyPage(provider))

        has("subscription_sharing_user_not_eligible") ->
            AiException("This ChatGPT account cannot use its plan in other apps. The plan, the workspace or the country may not allow it.")
        provider == AiProvider.CHATGPT && (status == 429 || has("subscription_sharing_usage_limit_exceeded")) ->
            AiException("You have reached a usage limit of your ChatGPT plan, or the limit you set for this app.", CHATGPT_USAGE)

        has("EntitlementError") ->
            AiException("This key has no OpenCode Go subscription. Subscribe, or choose OpenCode pay as you go.", AiClient.keyPage(provider))
        status == 403 && provider == AiProvider.OPENCODE -> AiException(
            "OpenCode does not allow this model here. Its free models only work inside OpenCode itself, and a workspace can " +
                "block others. Pick a paid model, or copy the request and paste it into OpenCode.",
        )
        status == 403 -> AiException("$company does not allow this for your account. $reason".trim(), AiClient.keyPage(provider))

        status == 404 || status == 410 || has("model_not_found", "DeploymentNotFound") || rejection.parameter == "model" ->
            if (provider == AiProvider.AZURE) {
                AiException("There is no deployment called \"${connection.model}\" at this address. Use the name of the deployment, not of the model.")
            } else {
                AiException("$company has no model called \"${connection.model}\", or your account cannot use it. Pick another one.")
            }

        status == 429 || has("rate_limit_exceeded", "rate_limit_error", "RESOURCE_EXHAUSTED") ->
            if (provider == AiProvider.OPENCODE_GO) {
                AiException(
                    "You have reached a usage limit of OpenCode Go. Wait until it resets, or turn on Use balance in the console.",
                    AiClient.keyPage(provider),
                )
            } else {
                AiException("You have reached a limit at $company. Wait a little and try again, or pick another model.")
            }
        status >= 500 || status == 408 || has(
            "server_error", "api_error", "overloaded_error", "timeout_error", "INTERNAL", "UNAVAILABLE",
            "subscription_sharing_usage_unavailable", "subscription_sharing_user_unavailable",
        ) ->
            AiException("$company is not available right now. Try again in a few minutes.")
        else -> AiException("$company could not answer${if (status > 0) " (HTTP $status)" else ""}. $reason".trim())
    }
}

private fun cannotLook(model: String, rejection: Rejection): Boolean {
    if (rejection.status == 401 || rejection.status == 403 || rejection.status == 429 || rejection.status >= 500) return false
    // The name of a model can have such a word in it as well.
    val message = rejection.message.orEmpty().replace(model.trim(), "", ignoreCase = true).lowercase().replace(Regex("\\s+"), " ")
    // A plan of ChatGPT names the part of the request that the model does not take.
    if ("subscription_sharing_unsupported_capability" in rejection.codes) return listOf("image", "content").any { it in rejection.parameter.orEmpty() || it in message }
    return CANNOT_LOOK.any { it.containsMatchIn(message) }
}

internal const val CANNOT_LOOK_TEXT = "This model cannot look at pictures. Pick another one in the settings."

internal fun refused(company: String) =
    AiException("$company declined this request. Describe the widget in other words, or pick another model.")

internal fun cutOff() = AiException("The answer was too long for the model. Ask for a simpler widget, or pick another model.")

internal fun noAnswer(company: String) = AiException("$company sent no answer. Try again, or pick another model.")

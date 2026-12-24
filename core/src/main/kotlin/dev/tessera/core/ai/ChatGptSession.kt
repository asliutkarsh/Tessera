package dev.tessera.core.ai

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Stored encrypted. [encode] is what goes into [AiConnection.credential].
 * Without tokens it still remembers which account and registration to use for the next sign-in.
 */
@Serializable
data class ChatGptSession(
    val email: String?,
    /** What OpenAI calls this installation. It belongs to one account and is used again for the next sign-in. */
    val clientId: String = "",
    /** The account, as OpenAI identifies it. An address can change or be shared. */
    val subject: String = "",
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val idToken: String? = null,
    /** When [accessToken] stops working, in epoch milliseconds. */
    val expiresAt: Long = 0,
) {
    fun encode(): String = JSON.encodeToString(serializer(), this)

    /** What to keep after signing out. */
    fun signedOut() = ChatGptSession(email, clientId, subject)

    override fun toString() = "ChatGptSession($email)"

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        fun decode(text: String): ChatGptSession? = try {
            JSON.decodeFromString(serializer(), text)
        } catch (_: SerializationException) {
            null
        }
    }
}

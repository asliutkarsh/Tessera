package dev.tessera.app.ui

import dev.tessera.app.data.AiSettings
import dev.tessera.core.ai.AiProvider
import kotlinx.coroutines.flow.StateFlow

/** What has something to be drawn, by an AI that is connected or by one in another app. */
interface AiUser {
    /** Null until it has been read. */
    val ai: StateFlow<AiSettings?>
    var notice: Notice?

    /** Whether there is enough to ask for. */
    val hasRequest: Boolean

    /** Whether a picture belongs to it, which does not fit into a text. */
    val hasPicture: Boolean

    /** Whether the user is asked which AI should draw. */
    fun chooseAi(isChoosing: Boolean)

    fun use(provider: AiProvider)

    /** The whole job, for an AI app that Tessera has no connection with. */
    suspend fun prompt(): String

    /** Takes the answer of another AI app. */
    fun paste(text: String)
}

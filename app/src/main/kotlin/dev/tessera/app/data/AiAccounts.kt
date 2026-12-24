package dev.tessera.app.data

import android.content.SharedPreferences
import dev.tessera.core.ai.AiConnection
import dev.tessera.core.ai.AiProvider
import dev.tessera.core.ai.ChatGptSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

/** A provider the user has set up. [label] is the signed-in address for a ChatGPT plan, and otherwise null. */
data class AiAccount(val provider: AiProvider, val model: String, val endpoint: String, val label: String?)

data class AiSettings(val selected: AiProvider? = null, val accounts: List<AiAccount> = emptyList()) {
    val current: AiAccount? get() = accounts.find { it.provider == selected }
}

/** AI providers and their credentials. Encrypted like the [Vault], but out of reach of `{{ secret.name }}`. */
class AiAccounts(
    private val accounts: AccountDao,
    private val sealer: Sealer,
    private val preferences: SharedPreferences,
) {
    val settings: Flow<AiSettings> = accounts.observeAll()
        .map { all ->
            val readable = all.mapNotNull { it.connection() }
            AiSettings(
                // When the chosen one cannot be read, nothing is chosen: a prompt must not go to another company instead.
                selected = readable.find { it.provider.name == all.first().provider }?.provider,
                accounts = readable.sortedBy { it.provider }.map { AiAccount(it.provider, it.model, it.endpoint, it.label) },
            )
        }
        .flowOn(Dispatchers.IO)

    /** The chosen provider with its credential, or null when none is set up. */
    suspend fun connection(provider: AiProvider? = null): AiConnection? = withContext(Dispatchers.IO) {
        (if (provider == null) accounts.chosen() else accounts.get(provider.name))?.connection()
    }

    /** Adds or replaces a provider and selects it. */
    suspend fun save(connection: AiConnection) = withContext(Dispatchers.IO) {
        val sealed = seal(connection.credential, connection.provider.name, connection.endpoint)
        accounts.upsertChosen(StoredAccount(connection.provider.name, connection.model, connection.endpoint, sealed, chosen = 0))
    }

    /** Does nothing for a provider that has been removed in the meantime. */
    suspend fun saveCredential(provider: AiProvider, credential: String) = withContext(Dispatchers.IO) {
        val endpoint = accounts.get(provider.name)?.endpoint ?: return@withContext
        accounts.setSealed(provider.name, endpoint, seal(credential, provider.name, endpoint))
    }

    suspend fun setModel(provider: AiProvider, model: String) = accounts.setModel(provider.name, model)

    suspend fun select(provider: AiProvider) = accounts.choose(provider.name)

    suspend fun remove(provider: AiProvider) = accounts.delete(provider.name)

    /** A `urn:uuid:` made once for this installation. "Sign in with ChatGPT" asks for one. */
    suspend fun hostId(): String = withContext(Dispatchers.IO) {
        synchronized(this@AiAccounts) {
            preferences.getString(HOST_ID, null)
                ?: "urn:uuid:${UUID.randomUUID()}".also { preferences.edit().putString(HOST_ID, it).commit() }
        }
    }

    private fun StoredAccount.connection(): AiConnection? {
        val known = AiProvider.entries.find { it.name == provider } ?: return null
        return sealer.open(sealed, context(provider, endpoint))?.let { AiConnection(known, it, model, endpoint) }
    }

    private val AiConnection.label: String?
        get() = if (provider == AiProvider.CHATGPT) ChatGptSession.decode(credential)?.email else null

    private fun seal(credential: String, provider: String, endpoint: String) = sealer.seal(credential, context(provider, endpoint))

    private fun context(provider: String, endpoint: String) = "ai\n$provider\n$endpoint"

    private companion object {
        const val HOST_ID = "hostId"
    }
}

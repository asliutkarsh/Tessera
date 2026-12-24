package dev.tessera.app.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tessera.app.data.AiAccount
import dev.tessera.app.data.AiAccounts
import dev.tessera.app.data.AiSettings
import dev.tessera.app.ui.Notice
import dev.tessera.core.ai.AiClient
import dev.tessera.core.ai.AiConnection
import dev.tessera.core.ai.AiException
import dev.tessera.core.ai.AiModel
import dev.tessera.core.ai.AiProvider
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The page of one provider. */
class ProviderViewModel(
    val provider: AiProvider,
    private val accounts: AiAccounts,
    private val ai: AiClient,
) : ViewModel() {
    enum class Work { LOADING_MODELS, TESTING, SAVING }

    /** Null until it has been read. */
    val settings: StateFlow<AiSettings?> = accounts.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** What is being typed. It stays in memory only, never in the saved state that Android writes to disk. */
    var key by mutableStateOf("")
    var endpoint by mutableStateOf("")
    var model by mutableStateOf(AiClient.defaultModel(provider).orEmpty())

    var models by mutableStateOf<List<AiModel>?>(null)

    var work by mutableStateOf<Work?>(null)
        private set

    var notice by mutableStateOf<Notice?>(null)
        private set

    init {
        viewModelScope.launch {
            accounts.settings.first().accounts.find { it.provider == provider }?.let {
                endpoint = it.endpoint
                model = it.model
            }
        }
    }

    fun differsFrom(saved: AiAccount?): Boolean =
        saved == null || key.isNotBlank() || model.trim() != saved.model || endpoint.trim() != saved.endpoint

    fun loadModels() = run(Work.LOADING_MODELS) { connection ->
        val found = ai.models(connection)
        if (found.isEmpty()) return@run Notice("This provider has no list of models. Type the name instead.")
        // What the app suggests may have been retired since. What the user chose stays.
        if (model.trim() == AiClient.defaultModel(provider) && found.none { it.id == model.trim() }) model = found.first().id
        models = found
        null
    }

    fun test() = run(Work.TESTING) { connection ->
        ai.ask(connection, "Answer with one short sentence.", "Say hello.")
        Notice("It works. ${connection.model} answered.")
    }

    fun save() = run(Work.SAVING) { connection ->
        // Refuses an address that is not Azure's, before the key is stored with it. Nothing is asked over the network.
        if (provider == AiProvider.AZURE) ai.models(connection)
        accounts.save(connection)
        key = ""
        Notice("Saved. New widgets are written with ${connection.model}.")
    }

    fun pick(choice: AiModel) {
        model = choice.id
        models = null
        notice = null
    }

    fun use() {
        viewModelScope.launch { accounts.select(provider) }
    }

    fun remove() {
        viewModelScope.launch {
            accounts.remove(provider)
            key = ""
            endpoint = ""
            model = AiClient.defaultModel(provider).orEmpty()
            notice = null
        }
    }

    fun forgetTyped() {
        key = ""
        notice = null
    }

    /** Works with what is typed, and with the saved key as long as no new one is. */
    private fun run(kind: Work, action: suspend (AiConnection) -> Notice?) {
        if (work != null) return
        work = kind
        notice = null
        viewModelScope.launch {
            try {
                val credential = key.trim().ifEmpty { accounts.connection(provider)?.credential }
                notice = if (credential == null) Notice("Add a key first.", isError = true)
                else action(AiConnection(provider, credential, model.trim(), endpoint.trim()))
            } catch (e: AiException) {
                notice = Notice(e.message.orEmpty(), e.link, isError = true)
            } finally {
                work = null
            }
        }
    }
}

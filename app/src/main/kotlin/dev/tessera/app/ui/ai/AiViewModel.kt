package dev.tessera.app.ui.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tessera.app.data.AiAccounts
import dev.tessera.app.data.AiSettings
import dev.tessera.app.ui.Notice
import dev.tessera.core.FetchResult
import dev.tessera.core.RestFetcher
import dev.tessera.core.RestSource
import dev.tessera.core.Sharing
import dev.tessera.core.ai.AiClient
import dev.tessera.core.ai.AiProvider
import dev.tessera.core.ai.ApiExample
import dev.tessera.core.ai.WidgetWriter
import dev.tessera.core.ai.WriteResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What came of looking up an address that the user mentioned. */
sealed interface Lookup {
    data object Loading : Lookup
    data class Found(val json: String) : Lookup
    data class Failed(val message: String) : Lookup
}

/** Outlives the sheet, so closing it by accident loses nothing. */
class AiViewModel(
    private val accounts: AiAccounts,
    ai: AiClient,
    private val fetcher: RestFetcher,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val writer = WidgetWriter(ai)

    /** Null until it has been read. */
    val settings: StateFlow<AiSettings?> = accounts.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var request by mutableStateOf(saved["request"] ?: "")
        private set

    var step by mutableStateOf<WidgetWriter.Step?>(null)
        private set

    var problem by mutableStateOf<Notice?>(null)
        private set

    /** A finished template, until the sheet has passed it on. */
    var answer by mutableStateOf<String?>(null)
        private set

    private val lookups = mutableStateMapOf<String, Lookup>()
    private var job: Job? = null

    /** The addresses in the description, each with its response if the user asked for it. */
    val addresses: Map<String, Lookup?>
        get() = ADDRESS.findAll(request).map { it.value.trimEnd('.', ',', ';', ':', '!', '?', ')') }
            .distinct().take(3).associateWith { lookups[it] }

    private val examples: List<ApiExample>
        get() = addresses.mapNotNull { (url, lookup) -> (lookup as? Lookup.Found)?.let { ApiExample(url, it.json) } }

    fun describe(text: String) {
        request = text.take(MAX_REQUEST)
        saved["request"] = request
    }

    fun lookUp(url: String) {
        lookups[url] = Lookup.Loading
        viewModelScope.launch {
            lookups[url] = when (val result = fetcher.fetchJson(RestSource(url))) {
                is FetchResult.Success -> Lookup.Found(result.body.decodeToString())
                is FetchResult.Failure -> Lookup.Failed(result.message)
            }
        }
    }

    fun leaveOut(url: String) {
        lookups.remove(url)
    }

    /** What one provider or key had to say makes no sense once there is another. */
    fun forgetProblem() {
        problem = null
    }

    fun select(provider: AiProvider) {
        forgetProblem()
        viewModelScope.launch { accounts.select(provider) }
    }

    fun write(current: String?) {
        if (step != null) return
        problem = null
        step = WidgetWriter.Step.WRITING
        job = viewModelScope.launch {
            try {
                val connection = accounts.connection()
                if (connection == null) {
                    problem = Notice("The saved key could not be read. Add it again in settings.", isError = true)
                    return@launch
                }
                when (val result = writer.write(connection, request, current, examples) { step = it }) {
                    is WriteResult.Ready -> answer = result.json
                    is WriteResult.Failed -> problem = Notice(result.message, result.link, isError = true)
                }
            } finally {
                step = null
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    /** The keys in a template can only be hidden when it can be read, and it is not handed to anyone with its keys. */
    fun canHandOver(current: String?): Boolean = current == null || try {
        Sharing.export(current)
        true
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: ClassCastException) {
        false
    }

    fun prompt(current: String?): String = WidgetWriter.prompt(request, current, examples)

    /**
     * An answer from another app to a [prompt] about the same [current] template.
     * One with mistakes in it is fine, because the editor points them out.
     */
    fun paste(text: String, current: String?) {
        val json = WidgetWriter.extractJson(text, current)
        problem = if (json == null) Notice("There is no widget in what you copied. Copy the whole answer and try again.", isError = true) else null
        answer = json
    }

    fun finish() {
        answer = null
        problem = null
        lookups.clear()
        describe("")
    }

    private companion object {
        val ADDRESS = Regex("""https://[^\s"'<>`]+""")

        /** Plenty for a description, and small enough to keep while the app is away. */
        const val MAX_REQUEST = 8_000
    }
}

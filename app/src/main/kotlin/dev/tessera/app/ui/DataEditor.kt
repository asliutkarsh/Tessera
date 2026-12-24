package dev.tessera.app.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.glance.appwidget.updateAll
import dev.tessera.app.data.SecretInfo
import dev.tessera.app.graph
import dev.tessera.app.widget.TesseraWidget
import dev.tessera.core.Alert
import dev.tessera.core.CalendarSource
import dev.tessera.core.CounterReset
import dev.tessera.core.CounterSource
import dev.tessera.core.FeedSource
import dev.tessera.core.JsonNode
import dev.tessera.core.NetworkSource
import dev.tessera.core.ParseResult
import dev.tessera.core.RestSource
import dev.tessera.core.Secret
import dev.tessera.core.Secrets
import dev.tessera.core.Slot
import dev.tessera.core.Source
import dev.tessera.core.StepsSource
import dev.tessera.core.TemplateEdits
import dev.tessera.core.TemplateParser
import dev.tessera.core.TextCard
import dev.tessera.core.Units
import dev.tessera.core.WeatherSource
import dev.tessera.core.WidgetTemplate
import dev.tessera.core.hosts
import dev.tessera.core.sha256
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.net.URLEncoder
import java.util.Locale

/** Where the user is in the Data tab, with what is typed there. Everything but [Sources] fills the whole editor. */
sealed interface DataPage {
    data object Sources : DataPage
    data object Kinds : DataPage

    data class Form(
        val kind: SourceKind,
        /** The address, the place, or what is counted. */
        val text: String = "",
        val goal: String = if (kind == SourceKind.STEPS) "8000" else "",
        val units: Units = if (Locale.getDefault().country in setOf("US", "LR", "MM")) Units.IMPERIAL else Units.METRIC,
        val resets: CounterReset = CounterReset.DAILY,
        val key: KeyUse? = null,
        val problem: String? = null,
    ) : DataPage

    class Opened(val name: String) : DataPage {
        val tree = TreeState()
    }

    /** Fills in a key that the template refers to but this phone does not have. */
    data class Key(val source: String, val host: String, val secret: String, val value: String = "") : DataPage

    data class NewAlert(
        val node: JsonNode,
        val test: AlertTest = AlertTest.ABOVE,
        val limit: String = "",
        val problem: String? = null,
    ) : DataPage
}

enum class SourceKind(val title: String, val about: String) {
    API("Web API", "An address that answers with data"),
    FEED("RSS feed", "News, blogs and podcasts"),
    WEATHER("Weather", "Now, today and the days ahead"),
    COUNTER("Counter", "Anything you count by tapping"),
    STEPS("Steps", "Counted by this phone"),
    CALENDAR("Calendar", "Your next events"),
}

/** How a web API wants its key. [savedAs] is set once the key is in the vault. */
data class KeyUse(
    val inAddress: Boolean = false,
    val name: String = "",
    val value: String = "",
    val savedAs: String? = null,
)

enum class AlertTest(val title: String, val operator: String) {
    ABOVE("Above", ">"),
    BELOW("Below", "<"),
    EQUAL("Equal to", "=="),
}

/** [uses] are the parts of the widget that go with the source, such as "card 2" and "an alert". */
data class Removal(val name: String, val uses: List<String>)

data class MissingKey(val source: String, val host: String, val secret: String)

/** The model of the Data tab: which page is open, and the changes to the template that follow from it. */
class DataEditor(private val model: AppViewModel, private val context: Context, private val scope: CoroutineScope) {
    private val repository = context.graph.repository
    private val vault = context.graph.vault

    private var pages by mutableStateOf(listOf<DataPage>(DataPage.Sources))
    val page: DataPage get() = pages.last()

    var isWorking by mutableStateOf(false)
        private set
    private var work: Job? = null

    /** Set while the user is asked whether a source may really go. */
    var removal by mutableStateOf<Removal?>(null)
        private set

    /** Null until the vault has been read. */
    val keys: StateFlow<List<SecretInfo>?> = vault.secrets.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    fun open(page: DataPage) {
        pages = pages + page
    }

    /** Replaces the page with an edited copy of itself. */
    fun type(page: DataPage) {
        pages = pages.dropLast(1) + page
    }

    fun back() {
        work?.cancel()
        close()
    }

    private fun close() {
        if (pages.size > 1) pages = pages.dropLast(1)
    }

    fun reset() {
        work?.cancel()
        removal = null
        pages = listOf(DataPage.Sources)
    }

    /** Undoing can take away the source that is open. */
    fun onUndo() {
        val opened = page as? DataPage.Opened ?: return
        if (model.validTemplate()?.sources?.containsKey(opened.name) != true) reset()
    }

    /** Adds what the form describes. An address or a place has to work first, so that a typo is noticed right here. */
    fun add(form: DataPage.Form) = work {
        val json = model.draft?.json ?: return@work
        val typed = form.text.trim()
        val goal = form.goal.trim().takeIf { it.isNotEmpty() }?.let {
            it.toDoubleOrNull()?.takeIf { number -> number > 0 } ?: return@work type(form.copy(problem = "Write the goal as a number, such as 8"))
        }
        var secret: Secret? = null
        val source: Source = when (form.kind) {
            SourceKind.API -> RestSource(address(typed)).let { plain ->
                val key = form.key ?: return@let plain
                if (key.name.isBlank()) return@work type(form.copy(problem = "Write the name that the key goes under"))
                val host = plain.host ?: return@let plain
                val found = secretFor(host, key) ?: return@work type(form.copy(problem = "Paste the key"))
                secret = found
                plain.withKey(key, found)
            }
            SourceKind.FEED -> FeedSource(address(typed))
            SourceKind.WEATHER -> WeatherSource(typed, form.units)
            SourceKind.COUNTER -> CounterSource(counterId(typed), goal, form.resets)
            SourceKind.STEPS -> if (goal == null) StepsSource() else StepsSource(goal)
            SourceKind.CALENDAR -> CalendarSource()
        }
        val wish = when (source) {
            is RestSource, is FeedSource -> source.host
            is CounterSource -> typed
            else -> null
        }
        val name = TemplateEdits.freeName(json, wish ?: form.kind.title)
        problem(TemplateEdits.putSource(json, name, source))?.let { return@work type(form.copy(problem = it)) }

        secret?.let {
            vault.save(it)
            type(form.copy(key = form.key?.copy(savedAs = it.name), problem = null))
        }
        if (source is NetworkSource) {
            fetch(name, source)?.let { problem -> return@work type((page as DataPage.Form).copy(problem = inPlainWords(problem))) }
        }
        // Starts the count at zero, or the preview would go on showing an example.
        if (source is CounterSource) repository.count(source.id, source.resets, 0.0)
        model.editValid { TemplateEdits.putSource(it, name, source) }
        pages = listOf(DataPage.Sources, DataPage.Opened(name))
        if (source !is NetworkSource) {
            model.access.ask(only(name, source), explain = false) { scope.launch { fetch(name, source) } }
        }
    }

    /** Only ever called from a button, like [AppViewModel.fetch], and contacts nothing but this one source. */
    fun fetch(name: String) {
        val source = model.validTemplate()?.sources?.get(name) ?: return
        work { fetch(name, source) }
    }

    /** Reads what a permission has opened up. Web addresses are left alone, because nobody pressed Fetch for them. */
    fun readPhone() {
        val sources = model.validTemplate()?.sources.orEmpty().filterValues { it is StepsSource || it is CalendarSource }
        if (sources.isEmpty()) return
        scope.launch { repository.refresh(WidgetTemplate(name = "Phone", sources = sources, layout = TextCard("")), force = true) }
    }

    /** Returns what went wrong, or null. */
    private suspend fun fetch(name: String, source: Source): String? {
        val template = only(name, source)
        if (repository.refresh(template, force = true)) return null
        return repository.observe(template).first().errors[name] ?: "That did not work. Try again"
    }

    /** Also removes what shows it, so then it asks first. */
    fun remove(name: String, isSure: Boolean = false) {
        val template = model.validTemplate() ?: return
        val uses = TemplateEdits.usesOf(model.draft?.json ?: return, name)
        if (uses.isNotEmpty() && !isSure) {
            removal = Removal(name, if (template.cards.size == 1) uses.map { if (it == "card 1") "the card" else it } else uses)
            return
        }
        model.editValid { TemplateEdits.removeSource(it, name) }
        reset()
        model.message("Removed $name")
    }

    fun keep() {
        removal = null
    }

    /** Puts a value on the card that the preview shows. */
    fun show(node: JsonNode, slot: Slot, card: Int) = model.editValid { TemplateEdits.bind(it, card, slot, node) }

    fun slots(node: JsonNode, card: Int): List<Slot> = model.draft?.let { TemplateEdits.slotsFor(it.json, card, node) }.orEmpty()

    fun addAlert(page: DataPage.NewAlert) {
        val limit = page.limit.trim().toBigDecimalOrNull()?.toPlainString()
            ?: return type(page.copy(problem = "Write a number, such as 90000 or 1.5"))
        // The name comes from a response, and braces in it would be read as part of the template.
        val name = page.node.name.filter { it !in "{}" }
        val alert = Alert(
            condition = "${page.node.expression} ${page.test.operator} $limit",
            message = "$name is ${page.test.title.lowercase()} $limit: {{ ${page.node.expression} }}",
        )
        val edited = TemplateEdits.addAlert(model.draft?.json ?: return, alert)
        problem(edited)?.let { return type(page.copy(problem = it)) }
        model.editValid { edited }
        close()
        model.validTemplate()?.let { model.access.ask(alertsOnly(it), explain = false) }
    }

    fun removeAlert(index: Int) = model.editValid { TemplateEdits.removeAlert(it, index) }

    fun addCountButtons(name: String, card: Int) = model.editValid { withCountButtons(it, card, name) }

    fun correct(counter: CounterSource, from: Double, to: Double) = work {
        repository.count(counter.id, counter.resets, to - from)
        TesseraWidget().updateAll(context)
    }

    fun missingKeys(template: WidgetTemplate, keys: List<SecretInfo>): List<MissingKey> =
        template.sources.flatMap { (name, source) ->
            if (source !is RestSource) return@flatMap emptyList()
            val host = source.host ?: return@flatMap emptyList()
            Secrets.namesIn((source.headers.values + source.url).joinToString("\n"))
                .filter { secret -> keys.none { it.name == secret && it.host.equals(host, ignoreCase = true) } }
                .map { MissingKey(name, host, it) }
        }

    fun saveKey(page: DataPage.Key) = work {
        val takenByAnotherHost = vault.secrets.first().any { it.name == page.secret && !it.host.equals(page.host, ignoreCase = true) }
        val name = if (takenByAnotherHost) freeSecretName(page.host) else page.secret
        vault.save(Secret(name, page.host, page.value.trim()))
        val source = model.validTemplate()?.sources?.get(page.source)
        if (takenByAnotherHost && source is RestSource) {
            val reference = Regex("""\{\{\s*secret\.${page.secret}\s*\}\}""")
            fun String.renamed() = replace(reference, "{{ secret.$name }}")
            val renamed = source.copy(url = source.url.renamed(), headers = source.headers.mapValues { it.value.renamed() })
            model.editValid { TemplateEdits.putSource(it, page.source, renamed) }
        }
        close()
        model.message("Key saved. Press Fetch to use it")
    }

    private fun work(block: suspend () -> Unit) {
        if (isWorking) return
        isWorking = true
        work = scope.launch {
            try {
                block()
            } finally {
                isWorking = false
            }
        }
    }

    private fun problem(json: String): String? = (TemplateParser.parse(json) as? ParseResult.Invalid)?.errors?.first()?.message

    /** A key that was typed gets a name of its own. An empty field means the one already saved for this host. */
    private suspend fun secretFor(host: String, key: KeyUse): Secret? =
        if (key.value.isBlank()) vault.secrets.first().firstOrNull { it.host.equals(host, ignoreCase = true) }?.let { vault.find(it.name) }
        else Secret(key.savedAs ?: freeSecretName(host), host, key.value.trim())

    private suspend fun freeSecretName(host: String): String {
        val taken = vault.secrets.first().map { it.name }
        val word = TemplateEdits.freeName("{}", host).lowercase().trimStart('_').take(30)
        val name = if (word.matches(Secrets.NAME)) word else "key"
        return generateSequence(2) { it + 1 }.map { "${name}_$it" }.let { sequenceOf(name) + it }.first { it !in taken }
    }
}

/** A template of just this source, to fetch or check it without touching the others. */
fun only(name: String, source: Source) = WidgetTemplate(name = name, sources = mapOf(name to source), layout = TextCard(""))

fun alertsOnly(template: WidgetTemplate) = WidgetTemplate(name = template.name, alerts = template.alerts, layout = TextCard(""))

/** Null when it contacts nothing, or when what it contacts depends on a value. */
val Source.host: String? get() = only("source", this).hosts.firstOrNull()

private fun address(typed: String) = if ("://" in typed) typed else "https://$typed"

/** The same words always give the same id, which is how two widgets come to share a count. */
private fun counterId(typed: String): String {
    val words = typed.lowercase()
    val id = words.replace(Regex("[^a-z0-9]+"), "_").trim('_')
    val isReadable = words.all { it.code < 128 } && id.matches(Regex("[a-z][a-z0-9_]{0,39}"))
    return if (isReadable) id else "c_" + sha256(words).take(16)
}

private fun RestSource.withKey(key: KeyUse, secret: Secret): RestSource {
    val name = key.name.trim()
    val reference = "{{ secret.${secret.name} }}"
    if (key.inAddress) return copy(url = withParameter(url, name, reference))
    // This header needs to say what kind of key follows, and the documentation of an API often only shows it in an example.
    val bare = name.equals("Authorization", ignoreCase = true) && ' ' !in secret.value
    return copy(headers = mapOf(name to if (bare) "Bearer $reference" else reference))
}

private fun withParameter(url: String, name: String, value: String): String {
    val encoded = URLEncoder.encode(name, "UTF-8")
    val address = url.substringBefore('#')
    val others = address.substringAfter('?', "").split('&').filter { it.isNotEmpty() && it.substringBefore('=') != encoded }
    return address.substringBefore('?') + "?" + (others + "$encoded=$value").joinToString("&")
}

package dev.tessera.app.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tessera.app.data.AiAccounts
import dev.tessera.app.data.AiSettings
import dev.tessera.app.data.WidgetStore
import dev.tessera.app.data.motionOf
import dev.tessera.app.widget.HomeWidgets
import dev.tessera.app.widget.requestPin
import dev.tessera.core.ai.AiConnection
import dev.tessera.core.ai.AiProvider
import dev.tessera.core.ai.Member
import dev.tessera.core.ai.MotionWriter
import dev.tessera.core.ai.Part
import dev.tessera.core.ai.SetWriter
import dev.tessera.core.ai.WidgetSet
import dev.tessera.core.ai.Written
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Describing a set of widgets, watching them being drawn, and changing all of them. There is one set at a time. It is written down
 * with every step, and its widgets are saved like all others, so what is finished stays when Android stops the app.
 */
class SetModel(
    private val context: Context,
    private val store: WidgetStore,
    private val writer: SetWriter,
    private val accounts: AiAccounts,
    private val home: HomeWidgets,
    private val saved: SavedStateHandle,
) : ViewModel(), AiUser {
    /** One widget that is being drawn, or waits until it is its turn. */
    class Work {
        var step by mutableStateOf<MotionWriter.Step?>(null)
        val draft = MutableStateFlow<String?>(null)
    }

    private val preferences = context.getSharedPreferences("set", Context.MODE_PRIVATE)

    var set by mutableStateOf(preferences.getString("set", null)?.let(WidgetSet::decode) ?: WidgetSet())
        private set

    /** What should be different about all of them. */
    var change by mutableStateOf(saved["setChange"] ?: "")
        private set

    override val ai: StateFlow<AiSettings?> = accounts.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The drawings of all saved widgets. */
    val drawings: StateFlow<Map<String, String>> = store.widgets.map { list -> list.associate { it.id to it.json } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    override var notice by mutableStateOf<Notice?>(null)
    var isChoosingAi by mutableStateOf(saved["choosingForSet"] ?: false)
        private set

    private val jobs = mutableStateListOf<Job>()
    val isWorking get() = jobs.isNotEmpty()

    /** Whether the style that all of them follow is being thought up. */
    var isStyling by mutableStateOf(false)
        private set
    val works = mutableStateMapOf<Part, Work>()

    /** Why a widget could not be drawn. */
    val problems = mutableStateMapOf<Part, Notice>()

    /** Whether there is something to look at, or still only a description. */
    val isBegun get() = set.style != null || isStyling

    init {
        // One that the user deletes does not belong to the set any more.
        viewModelScope.launch {
            store.widgets.collect {
                val deleted = set.members.filter { it.id != null && store.get(it.id!!) == null }.mapTo(mutableSetOf()) { it.part }
                if (deleted.isEmpty()) return@collect
                val left = set.members.filter { it.part !in deleted }
                if (left.isEmpty()) startOver() else update(set.copy(members = left))
            }
        }
    }

    private fun update(set: WidgetSet) {
        this.set = set
        preferences.edit().putString("set", set.encode()).apply()
    }

    fun describe(text: String) = update(set.copy(request = text.take(MAX_REQUEST)))

    fun setPlace(place: String) = update(set.copy(place = place.take(100)))

    fun toggle(part: Part) {
        val others = set.members.filter { it.part != part }
        if (others.size < set.members.size) update(set.copy(members = others))
        else if (others.size < WidgetSet.MAX_MEMBERS) update(set.copy(members = (others + Member(part)).sortedBy { it.part }))
    }

    fun resize(part: Part, size: WidgetSize) = update(set.with(Member(part, size.width, size.height)))

    fun describeChange(text: String) {
        change = text.take(MAX_REQUEST)
        saved["setChange"] = change
    }

    override fun chooseAi(isChoosing: Boolean) {
        isChoosingAi = isChoosing
        saved["choosingForSet"] = isChoosing
    }

    override fun use(provider: AiProvider) {
        notice = null
        viewModelScope.launch { accounts.select(provider) }
    }

    val isDescribed get() = set.request.isNotBlank() && set.members.size > 1 && (!set.hasWeather || set.place.isNotBlank())
    private val restyles get() = set.style != null && change.isNotBlank()
    override val hasRequest get() = if (set.style == null) isDescribed else restyles || set.missing.isNotEmpty()
    override val hasPicture get() = false

    private fun start(work: suspend (AiConnection) -> Unit) {
        notice = null
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val connection = accounts.connection()
            if (connection == null) {
                if (accounts.settings.first().selected != null) notice = Notice("The saved key could not be read. Add it again.", isError = true)
                chooseAi(true)
            } else work(connection)
        }
        jobs += job
        job.invokeOnCompletion { jobs -= job }
        job.start()
    }

    /** Draws the described set, or what is missing of it. */
    fun draw() {
        if (isWorking || !hasRequest) return
        start { connection ->
            if (set.style == null && !restyle(connection, set)) return@start
            drawMissing(connection)
        }
    }

    /** Gives all of them a new style, after what was said about them. */
    fun changeAll() {
        if (isWorking || !restyles) return
        val changed = set.copy(changes = set.changes + change.trim())
        start { connection -> if (restyle(connection, changed)) drawMissing(connection) }
    }

    /** Tries one of them again, while the others go on. */
    fun retry(part: Part) {
        if (part in works) return
        // Without a first one there is nothing yet that it could match.
        if (set.members.none(set::isDone)) return draw()
        val member = set.members.find { it.part == part } ?: return
        start { connection -> draw(connection, member, first()) }
    }

    fun stop() = jobs.toList().forEach { it.cancel() }

    private suspend fun restyle(connection: AiConnection, wanted: WidgetSet): Boolean {
        isStyling = true
        problems.clear()
        try {
            writer.problem(wanted)?.let { problem ->
                notice = Notice(problem, isError = true)
                return false
            }
            when (val written = writer.style(connection, wanted)) {
                is Written.Ready -> restyled(wanted, written.json)
                is Written.Failed -> {
                    notice = Notice(written.message, written.link, isError = true)
                    return false
                }
            }
            return true
        } finally {
            isStyling = false
        }
    }

    private fun restyled(wanted: WidgetSet, style: String) {
        update(set.copy(changes = wanted.changes, style = style, edition = set.edition + 1))
        describeChange("")
    }

    /** The finished widget that the others have to match. */
    private suspend fun first(): String? = set.members.firstOrNull(set::isDone)?.let { store.get(it.id!!)?.json }

    private suspend fun drawMissing(connection: AiConnection) {
        var first = first()
        val missing = set.missing.toMutableList()
        if (first == null && missing.isNotEmpty()) first = draw(connection, missing.removeAt(0), null) ?: return
        coroutineScope { missing.forEach { launch { draw(connection, it, first) } } }
    }

    private suspend fun draw(connection: AiConnection, member: Member, first: String?): String? {
        val work = Work()
        works[member.part] = work
        problems -= member.part
        val set = set
        try {
            val current = member.id?.let { store.get(it)?.json }
            when (val written = writer.draw(connection, set, member, first, current, { work.step = it }, { work.draft.value = it })) {
                is Written.Ready -> {
                    keep(member, written.json, set.edition)
                    return written.json
                }
                is Written.Failed -> problems[member.part] = Notice(written.message, written.link, isError = true)
            }
            return null
        } finally {
            works -= member.part
        }
    }

    private suspend fun keep(member: Member, json: String, edition: Int) {
        // It may have been deleted while it was drawn again.
        if (member.id != null && store.get(member.id!!) == null) return
        // Otherwise there could be a widget that the set does not know about.
        val id = withContext(NonCancellable) {
            val id = member.id?.also { store.change(it, json) } ?: store.add(json)
            update(set.with(member.copy(id = id, edition = edition)))
            id
        }
        bringHome(context, store, home, id, json)
    }

    override suspend fun prompt(): String {
        val drawings = set.members.mapNotNull { member -> member.id?.let { store.get(it) }?.let { member.part to it.json } }.toMap()
        return if (restyles) writer.prompt(set.copy(changes = set.changes + change.trim()), set.members, restyles = true, drawings)
        else writer.prompt(set, set.missing, restyles = false, drawings)
    }

    override fun paste(text: String) {
        val restyles = restyles
        val members = if (restyles) set.members else set.missing
        val answer = SetWriter.find(text, members)
        if (answer.drawings.isEmpty()) {
            notice = Notice("There are no widgets in what you copied. Copy the whole answer and try again.", isError = true)
            return
        }
        notice = null
        problems.clear()
        chooseAi(false)
        val job = viewModelScope.launch {
            if (restyles) restyled(set.copy(changes = set.changes + change.trim()), answer.style ?: set.style!!)
            // Some leave the style out, and then the widgets show it well enough.
            else if (set.style == null) restyled(set, answer.style ?: "{}")
            members.forEach { member -> answer.drawings[member.part]?.let { keep(member, it, set.edition) } }
            if (set.missing.isNotEmpty()) notice = Notice("Not all of the widgets were in the answer. You can have the others drawn on their own.")
        }
        jobs += job
        job.invokeOnCompletion { jobs -= job }
    }

    /** Asks the launcher to add one of them. */
    fun addToHome(id: String) {
        viewModelScope.launch { if (!requestPin(context, id)) notice = NO_PINNING }
    }

    /** Reads what the widgets show, once the user has allowed it. */
    fun refresh() {
        viewModelScope.launch {
            store.refresh(set.members.mapNotNull { it.id }.mapNotNull { store.get(it) }.flatMap { motionOf(it.json)?.sources?.values.orEmpty() }, force = false)
        }
    }

    /** The widgets stay, but another set can be described. */
    fun startOver() {
        stop()
        notice = null
        problems.clear()
        describeChange("")
        update(WidgetSet(place = set.place))
    }

    private companion object {
        const val MAX_REQUEST = 8_000
    }
}

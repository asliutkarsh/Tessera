package dev.tessera.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tessera.app.data.AiAccounts
import dev.tessera.app.data.AiSettings
import dev.tessera.app.data.PictureSlot
import dev.tessera.app.data.SavedWidget
import dev.tessera.app.data.WidgetStore
import dev.tessera.app.data.motionOf
import dev.tessera.app.data.receive
import dev.tessera.app.data.withPlace
import dev.tessera.app.widget.HomeWidgets
import dev.tessera.app.widget.perform
import dev.tessera.app.widget.requestPin
import dev.tessera.app.work.RefreshWorker
import dev.tessera.core.ai.AiProvider
import dev.tessera.core.ai.MotionWriter
import dev.tessera.core.ai.Order
import dev.tessera.core.ai.Written
import dev.tessera.core.motion.Tap
import dev.tessera.core.share.ShareLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

/** The sizes that a launcher usually offers, with roughly what they are in dp. */
enum class WidgetSize(val title: String, val width: Int, val height: Int) {
    SMALL("Small", 170, 170), WIDE("Wide", 360, 170), LARGE("Large", 360, 360)
}

/** What the studio is open for: a widget of the user, one that comes with the app, one from somebody else, or one that is being made. */
data class Subject(val id: String? = null, val readyMade: String? = null, val shared: Shared? = null) {
    val isNew get() = id == null && readyMade == null && shared == null
}

/** Describing a widget, watching it being drawn, and changing it. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MakerModel(
    private val context: Context,
    private val store: WidgetStore,
    private val writer: MotionWriter,
    private val accounts: AiAccounts,
    private val home: HomeWidgets,
    private val saved: SavedStateHandle,
) : ViewModel(), AiUser {
    /** What is being drawn now. [width] and [height] are known before there is anything to see. */
    class Work(val subject: Subject, val width: Int, val height: Int, val order: Order)

    val gallery = Gallery(context)
    val widgets: StateFlow<List<SavedWidget>?> = store.widgets.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    override val ai: StateFlow<AiSettings?> = accounts.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var request by mutableStateOf(saved["request"] ?: "")
        private set
    var size by mutableStateOf(saved.get<String>("size")?.let(WidgetSize::valueOf) ?: WidgetSize.WIDE)
        private set

    /** What should be different about the open widget. */
    var change by mutableStateOf(saved["change"] ?: "")
        private set

    private val newPicture = PictureSlot(context, saved, "picture")
    private val changePicture = PictureSlot(context, saved, "changePicture")

    var subject by mutableStateOf(savedSubject())
        private set
    var work by mutableStateOf<Work?>(null)
        private set
    var step by mutableStateOf<MotionWriter.Step?>(null)
        private set
    override var notice by mutableStateOf<Notice?>(null)

    /** Set when something came from outside the app, which then has to lie on top of everything else. */
    var hasArrived by mutableStateOf(false)

    /** Why something from outside the app cannot be opened. */
    var refusal by mutableStateOf<String?>(null)

    /** Whether the user is asked which AI should draw. */
    var isChoosingAi by mutableStateOf(saved["choosing"] ?: false)
        private set

    /** What there is of the drawing so far. */
    val draft = MutableStateFlow<String?>(null)
    private var job: Job? = null

    /** The drawing that is open, or null while there is none yet. */
    val drawing: StateFlow<String?> = snapshotFlow { subject }.flatMapLatest { subject ->
        when {
            subject?.id != null -> store.observe(subject.id).map { it?.json }
            else -> flow { emit(subject?.shared?.let { ShareLink.unpack(it.packed) } ?: subject?.readyMade?.let(gallery::json)) }.flowOn(Dispatchers.IO)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** What the user has filled in for the open widget, by the name of the source. */
    val answers: StateFlow<Map<String, JsonElement>> = snapshotFlow { subject?.id }.flatMapLatest { id -> if (id == null) flowOf(emptyMap()) else store.observeAnswers(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val canUndo: StateFlow<Boolean> = snapshotFlow { subject?.id }.flatMapLatest { id -> if (id == null) flowOf(false) else store.canUndo(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val isWorkingHere get() = work != null && work?.subject == subject

    fun describe(text: String) {
        request = text.take(MAX_REQUEST)
        saved["request"] = request
    }

    fun pick(size: WidgetSize) {
        this.size = size
        saved["size"] = size.name
    }

    fun describeChange(text: String) {
        change = text.take(MAX_REQUEST)
        saved["change"] = change
    }

    private val slot get() = if (subject?.isNew != false) newPicture else changePicture

    /** What the open widget, or else a new one, should look like. */
    val picture get() = slot.file
    override val hasPicture get() = picture != null

    fun addPicture(picture: Uri) {
        val slot = slot
        notice = null
        viewModelScope.launch { if (!slot.put(picture)) notice = Notice("This picture could not be opened. Pick another one.", isError = true) }
    }

    fun removePicture() = slot.clear()

    /** Takes a picture that another app has shared, for a new widget. */
    fun receivePicture(picture: Uri) {
        arrive(null)
        addPicture(picture)
    }

    private fun savedSubject(): Subject? {
        val id: String? = saved["id"]
        val readyMade: String? = saved["readyMade"]
        val packed: String? = saved["shared"]
        if (packed != null) return Subject(shared = Shared(packed, saved["sharedId"], saved["sharedBy"]))
        // A new one is gone when Android has stopped the app, and its description is still there.
        return if (id == null && readyMade == null) null else Subject(id, readyMade)
    }

    fun open(subject: Subject?) {
        if (subject == this.subject) return
        this.subject = subject
        saved["id"] = subject?.id
        saved["readyMade"] = subject?.readyMade
        // Android has little room for what it keeps, and a sender may have put anything in there.
        saved["shared"] = subject?.shared?.packed?.takeIf { it.length < MAX_KEPT }
        saved["sharedId"] = subject?.shared?.id
        saved["sharedBy"] = subject?.shared?.by
        notice = null
        describeChange("")
        changePicture.clear()
        refresh(force = false)
    }

    /** Opens something from outside the app. */
    fun arrive(subject: Subject?) {
        chooseAi(false)
        open(subject)
        hasArrived = true
    }

    /** Opens the widget in a link or a file from somebody else, to look at. It is neither saved nor allowed to read anything yet. */
    fun receive(address: Uri) {
        viewModelScope.launch {
            val received = receive(context, address)
            received.widget?.let { arrive(Subject(shared = Shared(ShareLink.pack(it.json)))) }
            refusal = received.problem
        }
    }

    /** Reads what the open widget shows. */
    fun refresh(force: Boolean) {
        val subject = subject?.takeIf { it.shared == null } ?: return
        viewModelScope.launch {
            val json = if (subject.id != null) store.get(subject.id)?.json else subject.readyMade?.let { withContext(Dispatchers.IO) { gallery.json(it) } }
            json?.let(::motionOf)?.let { store.refresh(it.sources.values, force) }
        }
    }

    override fun chooseAi(isChoosing: Boolean) {
        isChoosingAi = isChoosing
        saved["choosing"] = isChoosing
    }

    override fun use(provider: AiProvider) {
        notice = null
        viewModelScope.launch { accounts.select(provider) }
    }

    private suspend fun newOrder() = Order(request.trim(), size.width, size.height, picture = newPicture.bytes())

    /** What is asked for now: a change to the open widget, or a new one. */
    private suspend fun order(): Order {
        val json = subject?.takeIf { !it.isNew }?.let { drawing.first { json -> json != null } } ?: return newOrder()
        val motion = motionOf(json)!!
        return Order(change.trim(), motion.width.toInt(), motion.height.toInt(), json, changePicture.bytes())
    }

    override val hasRequest get() = hasPicture || (if (subject?.isNew != false) request else change).isNotBlank()

    /** Has the described widget drawn, or the described change made. */
    fun draw() {
        if (job?.isActive == true || !hasRequest) return
        notice = null
        job = viewModelScope.launch {
            val connection = accounts.connection()
            if (connection == null) {
                // With an account there would be a connection, unless the key has become unreadable.
                if (accounts.settings.first().selected != null) notice = Notice("The saved key could not be read. Add it again.", isError = true)
                chooseAi(true)
                return@launch
            }
            val slot = slot
            val picture = slot.file
            val order = order()
            if (picture != null && order.picture == null) {
                // Android and the user can empty the cache at any time.
                slot.clear()
                notice = Notice("The picture is not there any more. Add it again.", isError = true)
                return@launch
            }
            if (subject == null) open(Subject())
            val work = Work(subject!!, order.width, order.height, order)
            this@MakerModel.work = work
            step = MotionWriter.Step.READING
            try {
                when (val written = writer.write(connection, order, onStep = { step = it }, onDraft = { draft.value = it })) {
                    is Written.Ready -> {
                        // By now the field may hold what the next one shall be.
                        if (work.subject.isNew && request.trim() == order.request) describe("")
                        finish(work.subject, written.json)
                        // Another one may be there by now.
                        if (slot.file == picture) slot.clear()
                    }
                    is Written.Failed -> notice = Notice(written.message, written.link, isError = true)
                }
            } finally {
                this@MakerModel.work = null
                step = null
                draft.value = null
            }
        }
    }

    fun stop() {
        job?.cancel()
        if (subject?.isNew == true) open(null)
    }

    private suspend fun finish(subject: Subject, json: String) {
        val id = if (subject.id != null) subject.id.also { store.change(it, json) } else store.add(json)
        val isOpen = this.subject == subject
        if (isOpen) describeChange("")
        // Opening it reads its data.
        if (isOpen && subject.id == null) open(Subject(id)) else bringHome(context, store, home, id, json)
    }

    override suspend fun prompt(): String = writer.prompt(order())

    override fun paste(text: String) {
        val json = MotionWriter.find(text)?.takeIf { motionOf(it) != null }
        if (json == null) {
            notice = Notice("There is no widget in what you copied. Copy the whole answer and try again.", isError = true)
            return
        }
        notice = null
        chooseAi(false)
        val slot = slot
        viewModelScope.launch {
            if (subject == null) open(Subject())
            if (subject!!.isNew) describe("")
            finish(subject!!, json)
            slot.clear()
        }
    }

    fun undo() {
        val id = subject?.id ?: return
        viewModelScope.launch {
            store.undo(id)
            store.get(id)?.let { bringHome(context, store, home, id, it.json) }
        }
    }

    fun setPlace(place: String) {
        val subject = subject ?: return
        viewModelScope.launch {
            val json = drawing.value ?: return@launch
            finish(subject, withPlace(json, place.trim()))
        }
    }

    fun delete() {
        val id = subject?.id ?: return
        open(null)
        viewModelScope.launch {
            val places = store.places(id)
            store.delete(id)
            // They ask for another widget now.
            places.forEach { home.update(it) }
            RefreshWorker.reschedule(context)
        }
    }

    /** Does what a tap on the open widget asks for. One that is not saved can change the phone, but nothing in itself. */
    fun act(taps: List<Tap>) {
        if (Tap.Refresh in taps) refresh(force = true)
        viewModelScope.launch {
            val refused = perform(context, subject?.id.orEmpty(), taps - Tap.Refresh)
            if (refused != null) notice = Notice(refused, isError = true)
        }
    }

    /** Fills something in. A widget that comes with the app becomes one of the user's first. */
    fun answer(name: String, answer: JsonElement) {
        val subject = subject ?: return
        viewModelScope.launch {
            val id = subject.id ?: store.add(drawing.value ?: return@launch)
            store.setAnswer(id, name, answer)
            if (subject.id == null) open(Subject(id))
            home.updateAll(id, mapOf(name to 0.0))
        }
    }

    /** Puts widgets on top of each other as a new one, and opens it. */
    fun stack(items: List<GridItem>) {
        viewModelScope.launch {
            val cards = items.mapNotNull { item -> item.json()?.let { item.id to it } }
            if (cards.isNotEmpty()) open(Subject(store.stack(cards)))
        }
    }

    /** Makes the open widget one of the user's. */
    fun keep() {
        viewModelScope.launch { open(Subject(store.add(drawing.value ?: return@launch))) }
    }

    /** Asks the launcher to add the open widget. One that comes with the app becomes one of the user's first. */
    fun addToHome() {
        val subject = subject ?: return
        viewModelScope.launch {
            val id = subject.id ?: store.add(drawing.value ?: return@launch).also { open(Subject(it)) }
            if (!requestPin(context, id)) notice = NO_PINNING
        }
    }

    private companion object {
        /** Plenty for a description, and small enough to keep while the app is away. */
        const val MAX_REQUEST = 8_000
        const val MAX_KEPT = 50_000
    }
}

internal val NO_PINNING = Notice("This launcher does not let apps add widgets. Hold an empty spot on your home screen, tap Widgets, and find Tessera.")

/** Brings a changed drawing to the home screen, with its data. */
internal suspend fun bringHome(context: Context, store: WidgetStore, home: HomeWidgets, id: String, json: String) {
    motionOf(json)?.let { store.refresh(it.sources.values, force = false) }
    if (store.places(id).isEmpty()) return
    home.updateAll(id)
    RefreshWorker.reschedule(context)
}

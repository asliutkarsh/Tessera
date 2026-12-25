package dev.tessera.app

import android.app.Application
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.room.Room
import dev.tessera.app.data.AiAccounts
import dev.tessera.app.data.Backups
import dev.tessera.app.data.CalendarReader
import dev.tessera.app.data.DeviceReader
import dev.tessera.app.data.KeystoreKey
import dev.tessera.app.data.PhotoShelf
import dev.tessera.app.data.Sealer
import dev.tessera.app.data.StepReader
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.data.UnavailableException
import dev.tessera.app.data.WidgetStore
import dev.tessera.app.widget.Controls
import dev.tessera.app.widget.HomeWidgets
import dev.tessera.app.widget.Stages
import dev.tessera.app.work.RefreshWorker
import dev.tessera.core.RestFetcher
import dev.tessera.core.SourceFetcher
import dev.tessera.core.ai.AiClient
import dev.tessera.core.ai.MotionWriter
import okhttp3.OkHttpClient

class TesseraApp : Application() {
    val graph by lazy { AppGraph(this) }
    private var shown = Configuration()

    override fun onCreate() {
        super.onCreate()
        shown = Configuration(resources.configuration)
    }

    /** Widgets look different at night, in another language and with another wallpaper. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val changes = shown.updateFrom(newConfig)
        if (changes and (ActivityInfo.CONFIG_UI_MODE or ActivityInfo.CONFIG_LOCALE or NEW_COLORS) != 0) RefreshWorker.refreshDue(this)
    }

    private companion object {
        /** What Android reports when the colours of the system change. It has no public name. */
        const val NEW_COLORS = Int.MIN_VALUE
    }
}

/** The few objects that live as long as the process. */
class AppGraph(context: Context) {
    private val db = Room.databaseBuilder(context, TesseraDatabase::class.java, "tessera.db")
        .addMigrations(TesseraDatabase.TO_DRAWINGS)
        .build()
    val controls = Controls(context)
    private val device = DeviceReader(context, controls::isTorchOn)
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Shared, so that everything uses one pool of connections and threads. */
    val http = OkHttpClient()
    private val sources = SourceFetcher(RestFetcher(http))
    val stages = Stages(context)
    val aiAccounts = AiAccounts(db.accounts(), Sealer(KeystoreKey::get), preferences)
    val aiClient = AiClient(http, aiAccounts::saveCredential)
    val writer = MotionWriter(aiClient, sources::fetch, stages.ruler) { stages.locale }
    val store = WidgetStore(
        db = db,
        fetch = sources::fetch,
        readDevice = device::read,
        readCalendar = CalendarReader(context)::read,
        readSteps = StepReader(context)::read,
        readMusic = { throw UnavailableException("Nothing can be read yet") },
        readHealth = { throw UnavailableException("Nothing can be read yet") },
        isOnline = device::isOnline,
    )
    val home = HomeWidgets(context, store, stages)
    val photos = PhotoShelf(context)
    val backups = Backups(context, db)
}

val Context.graph: AppGraph get() = (applicationContext as TesseraApp).graph

package dev.tessera.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import dev.tessera.app.data.AiAccounts
import dev.tessera.app.data.AlertNotifier
import dev.tessera.app.data.AppSettings
import dev.tessera.app.data.CalendarReader
import dev.tessera.app.data.DeviceReader
import dev.tessera.app.data.ImageStore
import dev.tessera.app.data.KeystoreKey
import dev.tessera.app.data.Sealer
import dev.tessera.app.data.StepReader
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.data.Vault
import dev.tessera.app.data.WidgetRepository
import dev.tessera.core.FormatContext
import dev.tessera.core.RestFetcher
import dev.tessera.core.SourceFetcher
import dev.tessera.core.ai.AiClient
import okhttp3.OkHttpClient
import java.time.ZoneId

class TesseraApp : Application() {
    val graph by lazy { AppGraph(this) }
}

/** The few objects that live as long as the process. */
class AppGraph(context: Context) {
    private val db = Room.databaseBuilder(context, TesseraDatabase::class.java, "tessera.db").build()
    private val device = DeviceReader(context)
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val sealer = Sealer(KeystoreKey::get)

    /** Shared, so that everything uses one pool of connections and threads. */
    val http = OkHttpClient()
    val fetcher = RestFetcher(http)
    val images = ImageStore(context, fetcher)
    val settings = AppSettings(preferences)
    val vault = Vault(db.secrets(), sealer)
    val sources = SourceFetcher(fetcher, vault::find)
    val aiAccounts = AiAccounts(db.accounts(), sealer, preferences)
    val aiClient = AiClient(http, aiAccounts::saveCredential)
    val repository = WidgetRepository(
        db = db,
        fetcher = sources,
        images = images,
        notifier = AlertNotifier(context),
        readDevice = device::read,
        readCalendar = CalendarReader(context)::read,
        readSteps = StepReader(context)::read,
        isOnline = device::isOnline,
        format = {
            FormatContext(
                locale = context.resources.configuration.locales[0],
                zone = ZoneId.systemDefault(),
                now = System.currentTimeMillis(),
            )
        },
    )
}

val Context.graph: AppGraph get() = (applicationContext as TesseraApp).graph

package dev.tessera.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import dev.tessera.app.data.DeviceReader
import dev.tessera.app.data.ImageStore
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.data.WidgetRepository
import dev.tessera.core.FormatContext
import dev.tessera.core.RestFetcher
import java.time.ZoneId

class TesseraApp : Application() {
    val graph by lazy { AppGraph(this) }
}

/** The few objects that live as long as the process. */
class AppGraph(context: Context) {
    val fetcher = RestFetcher()
    val images = ImageStore(context, fetcher)
    val repository = WidgetRepository(
        db = Room.databaseBuilder(context, TesseraDatabase::class.java, "tessera.db").build(),
        fetcher = fetcher,
        images = images,
        readDevice = DeviceReader(context)::read,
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

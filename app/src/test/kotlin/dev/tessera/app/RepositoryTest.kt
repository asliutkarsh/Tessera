package dev.tessera.app

import android.content.Context
import androidx.room.Room
import org.robolectric.RuntimeEnvironment
import dev.tessera.app.data.ImageStore
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.data.WidgetRepository
import dev.tessera.core.FormatContext
import dev.tessera.core.RenderedCard
import dev.tessera.core.RestFetcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class RepositoryTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, TesseraDatabase::class.java).build()
    private var now = 1_700_000_000_000L
    private var calls = 0
    private var respond: () -> Pair<Int, String> = { 200 to """{"price":10}""" }
    private val fetcher = RestFetcher(
        OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            val (code, body) = respond()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody()).build()
        }.build(),
    )
    private val repository = WidgetRepository(
        db, fetcher, ImageStore(context, fetcher),
        readDevice = { Json.parseToJsonElement("""{"battery":{"level":50,"charging":true},"alarm":{"next":null}}""").jsonObject },
        format = { FormatContext(Locale.US, ZoneId.of("UTC"), now) },
    )
    private val price = """{ "name": "P", "sources": { "a": { "type": "rest", "url": "https://a.example", "sample": { "price": 1 } } },
        "layout": { "type": "metric", "label": "L", "value": "{{ $.price }}" } }"""
    private val deck = """{ "name": "D", "sources": { "d": { "type": "device" } }, "layout": { "type": "deck", "rotateMinutes": 30, "cards": [
        { "type": "text", "text": "one" }, { "type": "text", "text": "two" }, { "type": "text", "text": "{{ $.battery.level }}" } ] } }"""

    @After fun close() = db.close()

    private suspend fun value(appWidgetId: Int) = (repository.observePlaced(appWidgetId).first()!!.card as RenderedCard.Metric).value

    @Test fun placedWidgetsShowRealDataOnly() = runBlocking {
        assertNull(repository.observePlaced(1).first())
        val id = repository.save(null, price)
        repository.place(1, id)
        assertEquals("Samples stay out of placed widgets", "—", value(1))
        assertTrue(repository.refresh(id))
        assertEquals("10", value(1))
    }

    @Test fun failuresKeepTheLastGoodData() = runBlocking {
        val id = repository.save(null, price)
        repository.place(1, id)
        repository.refresh(id)
        respond = { 500 to "" }
        assertFalse(repository.refresh(id))
        assertEquals("10", value(1))
        assertEquals(mapOf("a" to "HTTP 500"), repository.observePlaced(1).first()!!.errors)
        respond = { 200 to """{"price":11}""" }
        repository.refresh(id)
        assertEquals("11", value(1))
        assertTrue(repository.observePlaced(1).first()!!.errors.isEmpty())
    }

    @Test fun backgroundRunsFetchOnlyWhatIsDue() = runBlocking {
        val id = repository.save(null, price)
        repository.save(null, price.replace("a.example", "unplaced.example"))
        repository.place(1, id)
        repository.refreshPlaced()
        repository.refreshPlaced()
        assertEquals(1, calls)
        now += 30 * 60_000
        repository.refreshPlaced()
        assertEquals(2, calls)
        assertEquals("Pruning keeps what is in use", "10", value(1))
    }

    @Test fun decksTurnByHandAndOnSchedule() = runBlocking {
        val id = repository.save(null, deck)
        repository.place(1, id)
        repository.refreshPlaced()
        suspend fun page() = repository.observePlaced(1).first()!!.page
        assertEquals(0, page())
        repository.turnPage(1, -1)
        assertEquals("Wraps around", 2, page())
        assertEquals("50", (repository.observePlaced(1).first()!!.card as RenderedCard.Text).text)
        repository.turnPage(1, 1)
        repository.refreshPlaced()
        assertEquals("Not due yet", 0, page())
        now += 30 * 60_000
        repository.refreshPlaced()
        assertEquals(1, page())
    }

    @Test fun deletingATemplateEmptiesItsWidgets() = runBlocking {
        val id = repository.save(null, price)
        repository.place(1, id)
        repository.delete(id)
        assertNull(repository.observePlaced(1).first())
        assertTrue(repository.templates.first().isEmpty())
    }
}

package dev.tessera.app

import android.content.Context
import android.net.Uri
import androidx.room.Room
import dev.tessera.app.data.Backups
import dev.tessera.app.data.PhotoShelf
import dev.tessera.app.data.Restored
import dev.tessera.app.data.STEPS
import dev.tessera.app.data.StoredCount
import dev.tessera.app.data.TesseraDatabase
import dev.tessera.app.data.WidgetStore
import dev.tessera.app.data.motionOf
import dev.tessera.app.widget.PhonePictures
import dev.tessera.core.motion.Tap
import dev.tessera.core.share.Backup
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** From one phone to another. Each has a database of its own, and they share the folder of photos. */
@RunWith(RobolectricTestRunner::class)
class BackupsTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private var now = ZonedDateTime.parse("2026-06-10T12:00:00Z[UTC]")
    private val file = Uri.parse("content://files/backup.zip")
    private val photos = PhonePictures.folder(context)

    private inner class Phone {
        val db = Room.inMemoryDatabaseBuilder(context, TesseraDatabase::class.java).build()
        val store = WidgetStore(
            db, fetch = { error("No network") }, readDevice = { buildJsonObject {} }, readCalendar = { _, _ -> buildJsonObject {} },
            readSteps = { null }, readMusic = { buildJsonObject {} }, readHealth = { buildJsonObject {} }, isOnline = { true }, now = { now },
        )
        val backups = Backups(context, db)

        suspend fun save(): ByteArray = ByteArrayOutputStream().also { shadowOf(context.contentResolver).registerOutputStream(file, it); backups.save(file) }.toByteArray()
        suspend fun restore(bytes: ByteArray): Restored {
            shadowOf(context.contentResolver).registerInputStream(file, ByteArrayInputStream(bytes))
            return backups.restore(file)
        }

        /** Everything that a backup is about, to compare. */
        suspend fun everything() = listOf(
            db.widgets().all().sortedBy { it.id }, db.widgets().all().sortedBy { it.id }.map { widget -> db.widgets().versions(widget.id).map { it.json } },
            db.widgets().all().flatMap { db.counts().of(it.id) }.sortedBy { it.id + it.period }, db.answers().all().sortedBy { it.id }, db.counts().periods(STEPS),
        )
    }

    private val old = Phone()
    private val new = Phone()

    @After fun close() {
        old.db.close()
        new.db.close()
    }

    private fun json(name: String, data: String) = """{ "name": "$name", "size": [170, 170], "data": { $data }, "draw": [] }"""
    private val water = json("Water ☕", """"cups": { "type": "counter", "goal": 8 }""")
    private val album = json("Album", """"pics": { "type": "photos", "count": 2 }, "todo": { "type": "list" }, "who": { "type": "contacts" }""")
    private val photo = "photo:11111111-2222-4333-8444-555555555555.jpg"
    private val picture = ByteArray(50_000) { (it % 97).toByte() }

    private fun photo(): File = File(photos.apply { mkdirs() }, photo.substringAfter(':'))

    /** Fills the old phone, and returns the ids of the counter, the album and a stack of both. */
    private suspend fun fill(): Triple<String, String, String> {
        photo().writeBytes(picture)
        val cups = old.store.add(water.replace("8", "6"))
        old.store.change(cups, water.replace("8", "7"))
        old.store.change(cups, water)
        repeat(3) {
            old.store.act(cups, listOf(Tap.Add("cups", 2.1)))
            now = now.plusDays(1)
        }
        val shelf = old.store.add(album)
        old.store.setAnswer(shelf, "pics", Json.parseToJsonElement("""["$photo"]"""))
        old.store.setAnswer(shelf, "todo", Json.parseToJsonElement("""[{"text":"Milk 🦊","done":true}]"""))
        old.store.setAnswer(shelf, "who", Json.parseToJsonElement("""[{"name":"Maya","number":"+1 555 0100"}]"""))
        old.db.counts().upsert(StoredCount(STEPS, "2026-06-09", 8123.0))
        return Triple(cups, shelf, old.store.stack(listOf(cups to water, shelf to album)))
    }

    @Test fun `another phone gets everything, and a second time nothing more`() = runBlocking {
        val (cups, _, stack) = fill()
        old.store.place(7, cups)
        val saved = old.save()
        photos.deleteRecursively()
        assertEquals(Restored(added = 3, known = 0, unreadable = 0), new.restore(saved))
        assertEquals(old.everything(), new.everything())
        assertArrayEquals(picture, photo().readBytes())
        assertTrue("only the launcher knows the places", new.store.places().isEmpty())

        // The counters and photos of the stack belong to it.
        val data = new.store.contents(stack, motionOf(new.store.get(stack)!!.json)!!).first().data
        assertEquals("""["$photo"]""", "${Json.parseToJsonElement("${data["1/pics"]}").let { (it as kotlinx.serialization.json.JsonObject)["items"] }}")
        assertTrue("${data["0/cups"]}", "\"best\":0" in "${data["0/cups"]}" && "2.1" in "${data["0/cups"]}")

        assertEquals(Restored(added = 0, known = 3, unreadable = 0), new.restore(saved))
        assertEquals(old.everything(), new.everything())
        new.store.undo(cups)
        assertEquals(water.replace("8", "7"), new.store.get(cups)!!.json)
    }

    @Test fun `what is on the phone stays, and only what is missing is added`() = runBlocking {
        val (cups, shelf) = fill()
        val saved = old.save()
        now = ZonedDateTime.parse("2026-06-12T12:00:00Z[UTC]")
        old.store.act(cups, listOf(Tap.Set("cups", 9.0)))
        old.store.change(cups, water.replace("170", "180"))
        old.store.setAnswer(shelf, "todo", Json.parseToJsonElement("[]"))
        old.db.counts().upsert(StoredCount(STEPS, "2026-06-09", 9000.0))
        val before = old.everything()
        assertEquals("the one that was changed is still known, because it looked like that before", Restored(added = 0, known = 3, unreadable = 0), old.restore(saved))
        assertEquals(before, old.everything())
        old.store.delete(shelf)
        assertEquals(Restored(added = 1, known = 2, unreadable = 0), old.restore(saved))
        assertNotNull(old.store.answer(shelf, "who"))
    }

    @Test fun `a widget that was changed on two phones is there twice, however often that is restored`() = runBlocking {
        val (cups) = fill()
        val saved = old.save()
        new.db.widgets().upsert(old.store.get(cups)!!.copy(json = water.replace("goal", "sample")))
        new.db.counts().upsert(StoredCount("$cups/cups", "2026-06-10", 1.0))
        assertEquals(Restored(added = 3, known = 0, unreadable = 0), new.restore(saved))
        assertEquals(Restored(added = 0, known = 3, unreadable = 0), new.restore(saved))
        assertEquals(4, new.store.widgets.first().size)
        val twin = new.store.widgets.first().single { it.json == water }
        assertEquals(3, new.db.counts().of(twin.id).size)
        assertEquals("nothing is mixed", 1.0, new.db.counts().get("$cups/cups", "2026-06-10")!!, 0.0)
        assertEquals(1, new.db.counts().of(cups).size)
    }

    @Test fun `photos that came back are not cleared away before their widgets are there`() = runBlocking {
        fill()
        val saved = old.save()
        assertTrue(photo().setLastModified(1_000_000))
        new.restore(saved)
        PhotoShelf(context).keepOnly(emptyList())
        assertTrue(photo().exists())
        assertTrue(photo().setLastModified(1_000_000))
        PhotoShelf(context).keepOnly(new.store.answers())
        assertTrue("a widget shows it", photo().exists())
    }

    @Test fun `half a file changes nothing, and leaves nothing behind`() = runBlocking {
        fill()
        val saved = old.save()
        val problem = assertThrows(Backup.UnreadableException::class.java) { runBlocking { new.restore(saved.copyOf(saved.size / 2)) } }.problem
        assertEquals(Backup.Problem.DAMAGED, problem)
        assertEquals(Backup.Problem.NO_BACKUP, assertThrows(Backup.UnreadableException::class.java) { runBlocking { new.restore("hello".toByteArray()) } }.problem)
        assertTrue(new.store.widgets.first().isEmpty())
        assertNull(context.cacheDir.listFiles().orEmpty().find { it.name.startsWith("restore") })
    }

    @Test fun `keys are not in it`() = runBlocking {
        old.db.accounts().upsert(dev.tessera.app.data.StoredAccount("CHATGPT", "a-model", "https://secret.example", "not-a-real-key".toByteArray(), 1))
        old.store.add(water)
        val text = java.util.zip.ZipInputStream(old.save().inputStream()).use { zip -> zip.nextEntry; zip.readBytes().decodeToString() }
        assertTrue("Water" in text)
        assertFalse(text, "a-model" in text || "secret.example" in text || "real" in text)
    }
}

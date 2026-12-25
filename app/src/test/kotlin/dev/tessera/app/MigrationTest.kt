package dev.tessera.app

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import dev.tessera.app.data.CachedResponse
import dev.tessera.app.data.Placed
import dev.tessera.app.data.SavedWidget
import dev.tessera.app.data.StoredAnswer
import dev.tessera.app.data.TesseraDatabase
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    private val context = RuntimeEnvironment.getApplication()

    /** The statements that an earlier version of the app ran, from the schema it was released with. */
    private fun SQLiteDatabase.create(earlier: Int) {
        val schema = Json.parseToJsonElement(File("schemas/dev.tessera.app.data.TesseraDatabase/$earlier.json").readText())
            .jsonObject.getValue("database").jsonObject
        schema.getValue("entities").jsonArray.map { it.jsonObject }.forEach { table ->
            (listOf(table) + table["indices"]?.jsonArray.orEmpty().map { it.jsonObject }).forEach {
                execSQL(it.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table.getValue("tableName").jsonPrimitive.content))
            }
        }
        schema.getValue("setupQueries").jsonArray.forEach { execSQL(it.jsonPrimitive.content) }
        version = earlier
    }

    @Test fun `an update from an older version keeps data and accounts, and leaves the templates alone`() = runBlocking {
        listOf(1, 2, 3).forEach { earlier ->
            val name = "old$earlier.db"
            val file = context.getDatabasePath(name).apply { parentFile!!.mkdirs() }
            SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
                old.create(earlier)
                if (earlier < 3) old.execSQL("INSERT INTO templates VALUES ('t', 'Gold', '{}', 5)")
                old.execSQL("INSERT INTO responses (`key`, body, fetchedAt, error) VALUES ('good', '{\"a\":1}', 9, NULL), ('bad', NULL, NULL, 'HTTP 500')")
                if (earlier > 1) {
                    old.execSQL("INSERT INTO ai_accounts (provider, model, endpoint, sealed, chosen) VALUES ('GEMINI', 'flash', '', x'01', 1)")
                    old.execSQL("INSERT INTO counts VALUES ('water', '2026-01-01', 3)")
                }
            }
            val db = Room.databaseBuilder(context, TesseraDatabase::class.java, name).addMigrations(TesseraDatabase.TO_DRAWINGS).build()
            try {
                assertEquals(CachedResponse("good", """{"a":1}""", 9, null, failed = false), db.responses().get("good"))
                assertEquals(CachedResponse("bad", null, null, "HTTP 500", failed = false), db.responses().get("bad"))
                if (earlier > 1) {
                    assertEquals("flash", db.accounts().observeAll().first().single().model)
                    assertEquals(3.0, db.counts().get("water", "2026-01-01")!!, 0.0)
                }
                assertEquals(emptyList<SavedWidget>(), db.widgets().all())
                db.widgets().upsert(SavedWidget("w", "Tea", "{}", 5))
                db.widgets().change(SavedWidget("w", "Chai", "{}", 6))
                db.placed().upsert(Placed(7, "w"))
                assertEquals("Chai", db.widgets().placed().single().name)
                db.answers().upsert(StoredAnswer("w/name", "1"))
                if (earlier < 3) assertEquals("Gold", db.openHelper.readableDatabase.query("SELECT name FROM templates").use { it.moveToFirst(); it.getString(0) })
            } finally {
                db.close()
            }
        }
    }
}

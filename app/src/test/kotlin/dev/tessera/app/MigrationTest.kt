package dev.tessera.app

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import dev.tessera.app.data.CachedResponse
import dev.tessera.app.data.Placement
import dev.tessera.app.data.SavedTemplate
import dev.tessera.app.data.StoredCount
import dev.tessera.app.data.TesseraDatabase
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    private val context = RuntimeEnvironment.getApplication()

    /** The statements that version 0.1 of the app ran, from the schema it was released with. */
    private fun SQLiteDatabase.createVersion1() {
        val schema = Json.parseToJsonElement(File("schemas/dev.tessera.app.data.TesseraDatabase/1.json").readText())
            .jsonObject.getValue("database").jsonObject
        schema.getValue("entities").jsonArray.map { it.jsonObject }.forEach { table ->
            execSQL(table.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table.getValue("tableName").jsonPrimitive.content))
        }
        schema.getValue("setupQueries").jsonArray.forEach { execSQL(it.jsonPrimitive.content) }
        version = 1
    }

    @Test fun `an update from 0_1 keeps widgets, placements and data`() = runBlocking {
        val file = context.getDatabasePath("old.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            old.createVersion1()
            old.execSQL("INSERT INTO templates VALUES ('t', 'Gold', '{}', 5)")
            old.execSQL("INSERT INTO placements VALUES (7, 't', 2, 6)")
            old.execSQL("INSERT INTO responses VALUES ('good', '{\"a\":1}', 9, NULL), ('bad', NULL, NULL, 'HTTP 500')")
        }
        val db = Room.databaseBuilder(context, TesseraDatabase::class.java, "old.db").build()
        try {
            assertEquals(listOf(SavedTemplate("t", "Gold", "{}", 5)), db.templates().all())
            assertEquals(listOf(Placement(7, "t", 2, 6)), db.placements().all())
            assertEquals(CachedResponse("good", """{"a":1}""", 9, null, failed = false), db.responses().get("good"))
            assertEquals(CachedResponse("bad", null, null, "HTTP 500", failed = false), db.responses().get("bad"))
            db.counts().upsert(StoredCount("water", "2026-01-01", 3.0))
            assertEquals(3.0, db.counts().get("water", "2026-01-01")!!, 0.0)
            assertEquals(emptyList<Any>(), db.secrets().observeAll().first())
        } finally {
            db.close()
        }
    }
}

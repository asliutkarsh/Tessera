package dev.tessera.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "templates")
data class SavedTemplate(
    @PrimaryKey val id: String,
    val name: String,
    /** Exactly what the author wrote, so the editor can show it back. */
    val json: String,
    val updatedAt: Long,
)

/** Which template a widget on the home screen shows, and which page of it. */
@Entity(tableName = "placements")
data class Placement(
    @PrimaryKey val appWidgetId: Int,
    val templateId: String,
    val page: Int = 0,
    val turnedAt: Long,
)

/** The last good response for a request, and the error if a later attempt failed. */
@Entity(tableName = "responses")
data class CachedResponse(
    @PrimaryKey val key: String,
    val body: String?,
    val fetchedAt: Long?,
    val error: String?,
)

@Dao
interface TemplateDao {
    @Query("SELECT * FROM templates ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<SavedTemplate>>

    @Query("SELECT * FROM templates")
    suspend fun all(): List<SavedTemplate>

    @Query("SELECT * FROM templates WHERE id = :id")
    fun observe(id: String): Flow<SavedTemplate?>

    @Query("SELECT * FROM templates WHERE id = :id")
    suspend fun get(id: String): SavedTemplate?

    @Query("SELECT DISTINCT t.* FROM templates t JOIN placements p ON p.templateId = t.id")
    suspend fun placed(): List<SavedTemplate>

    @Upsert
    suspend fun upsert(template: SavedTemplate)

    @Query("DELETE FROM templates WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface PlacementDao {
    @Query("SELECT * FROM placements WHERE appWidgetId = :appWidgetId")
    fun observe(appWidgetId: Int): Flow<Placement?>

    @Query("SELECT * FROM placements WHERE appWidgetId = :appWidgetId")
    suspend fun get(appWidgetId: Int): Placement?

    @Query("SELECT * FROM placements")
    suspend fun all(): List<Placement>

    @Upsert
    suspend fun upsert(placement: Placement)

    /** Adds in SQL so that quick taps on an arrow are all counted. */
    @Query("UPDATE placements SET page = page + :by, turnedAt = :now WHERE appWidgetId = :appWidgetId")
    suspend fun turn(appWidgetId: Int, by: Int, now: Long)

    @Query("DELETE FROM placements WHERE appWidgetId = :appWidgetId")
    suspend fun delete(appWidgetId: Int)

    @Query("DELETE FROM placements WHERE templateId = :templateId")
    suspend fun deleteFor(templateId: String)
}

@Dao
interface ResponseDao {
    @Query("SELECT * FROM responses WHERE `key` IN (:keys)")
    fun observe(keys: List<String>): Flow<List<CachedResponse>>

    @Query("SELECT * FROM responses WHERE `key` = :key")
    suspend fun get(key: String): CachedResponse?

    @Upsert
    suspend fun upsert(response: CachedResponse)

    @Query("DELETE FROM responses WHERE `key` NOT IN (:keys)")
    suspend fun deleteExcept(keys: List<String>)
}

@Database(entities = [SavedTemplate::class, Placement::class, CachedResponse::class], version = 1)
abstract class TesseraDatabase : RoomDatabase() {
    abstract fun templates(): TemplateDao
    abstract fun placements(): PlacementDao
    abstract fun responses(): ResponseDao
}

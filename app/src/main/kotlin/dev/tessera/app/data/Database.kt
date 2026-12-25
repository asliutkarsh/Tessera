package dev.tessera.app.data

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** A widget the user has made or picked. [json] is the drawing. */
@Entity(tableName = "widgets")
data class SavedWidget(@PrimaryKey val id: String, val name: String, val json: String, val updatedAt: Long)

/** What a widget looked like before a change, to go back to. */
@Entity(tableName = "versions", indices = [Index("widgetId")])
data class SavedVersion(@PrimaryKey(autoGenerate = true) val id: Long = 0, val widgetId: String, val json: String)

/** Which widget is shown at a place on the home screen. */
@Entity(tableName = "placed")
data class Placed(@PrimaryKey val appWidgetId: Int, val widgetId: String)

/** The last good response for a request, and the error if a later attempt failed. */
@Entity(tableName = "responses")
data class CachedResponse(
    @PrimaryKey val key: String,
    val body: String?,
    val fetchedAt: Long?,
    val error: String?,
    /** Whether the error is the source's fault. A phone without a connection says nothing about the site. */
    @ColumnInfo(defaultValue = "0") val failed: Boolean = false,
)

/** The count of one period of a counter. [period] is its first day, as an ISO date. */
@Entity(tableName = "counts", primaryKeys = ["id", "period"])
data class StoredCount(val id: String, val period: String, val count: Double)

/** What somebody filled in or set going for a source of a widget. [id] is the widget and the name of the source, as in [StoredCount]. */
@Entity(tableName = "answers")
data class StoredAnswer(@PrimaryKey val id: String, val body: String)

/** A provider of [AiAccounts]. The one with the highest [chosen] is the one in use. */
@Entity(tableName = "ai_accounts")
class StoredAccount(
    @PrimaryKey val provider: String,
    val model: String,
    val endpoint: String,
    val sealed: ByteArray,
    val chosen: Int,
)

@Dao
abstract class WidgetDao {
    @Query("SELECT * FROM widgets ORDER BY updatedAt DESC")
    abstract fun observeAll(): Flow<List<SavedWidget>>

    @Query("SELECT * FROM widgets")
    abstract suspend fun all(): List<SavedWidget>

    @Query("SELECT * FROM widgets WHERE id = :id")
    abstract fun observe(id: String): Flow<SavedWidget?>

    @Query("SELECT * FROM widgets WHERE id = :id")
    abstract suspend fun get(id: String): SavedWidget?

    @Query("SELECT DISTINCT w.* FROM widgets w JOIN placed p ON p.widgetId = w.id")
    abstract suspend fun placed(): List<SavedWidget>

    @Upsert
    abstract suspend fun upsert(widget: SavedWidget)

    @Upsert
    abstract suspend fun keep(version: SavedVersion)

    /** The oldest first. */
    @Query("SELECT * FROM versions WHERE widgetId = :widgetId ORDER BY id")
    abstract suspend fun versions(widgetId: String): List<SavedVersion>

    @Query("SELECT * FROM versions WHERE widgetId = :widgetId ORDER BY id DESC LIMIT 1")
    protected abstract suspend fun lastVersion(widgetId: String): SavedVersion?

    @Query("SELECT COUNT(*) FROM versions WHERE widgetId = :widgetId")
    abstract fun countVersions(widgetId: String): Flow<Int>

    @Query("DELETE FROM versions WHERE id = :id")
    protected abstract suspend fun deleteVersion(id: Long)

    @Query("DELETE FROM versions WHERE widgetId = :widgetId AND id NOT IN (SELECT id FROM versions WHERE widgetId = :widgetId ORDER BY id DESC LIMIT :count)")
    protected abstract suspend fun keepVersions(widgetId: String, count: Int)

    /** Saves a change, and keeps what was there. */
    @Transaction
    open suspend fun change(widget: SavedWidget) {
        get(widget.id)?.let { keep(SavedVersion(widgetId = widget.id, json = it.json)) }
        keepVersions(widget.id, MAX_VERSIONS)
        upsert(widget)
    }

    /** Takes the last change back. [restore] makes a widget of an earlier drawing. */
    @Transaction
    open suspend fun undo(id: String, restore: (json: String) -> SavedWidget) {
        val last = lastVersion(id) ?: return
        upsert(restore(last.json))
        deleteVersion(last.id)
    }

    @Query("DELETE FROM widgets WHERE id = :id")
    protected abstract suspend fun deleteWidget(id: String)

    @Query("DELETE FROM versions WHERE widgetId = :id")
    protected abstract suspend fun deleteVersions(id: String)

    @Query("DELETE FROM placed WHERE widgetId = :id")
    protected abstract suspend fun deletePlaces(id: String)

    @Query("DELETE FROM counts WHERE id LIKE :id || '/%'")
    protected abstract suspend fun deleteCounts(id: String)

    @Query("DELETE FROM answers WHERE id LIKE :id || '/%'")
    protected abstract suspend fun deleteAnswers(id: String)

    @Transaction
    open suspend fun delete(id: String) {
        deleteWidget(id)
        deleteVersions(id)
        deletePlaces(id)
        deleteCounts(id)
        deleteAnswers(id)
    }

    companion object {
        const val MAX_VERSIONS = 30
    }
}

@Dao
interface PlacedDao {
    @Query("SELECT * FROM placed WHERE appWidgetId = :appWidgetId")
    suspend fun get(appWidgetId: Int): Placed?

    @Query("SELECT * FROM placed")
    suspend fun all(): List<Placed>

    @Upsert
    suspend fun upsert(placed: Placed)

    @Query("DELETE FROM placed WHERE appWidgetId IN (:appWidgetIds)")
    suspend fun delete(appWidgetIds: List<Int>)
}

@Dao
interface ResponseDao {
    @Query("SELECT * FROM responses WHERE `key` IN (:keys)")
    fun observe(keys: List<String>): Flow<List<CachedResponse>>

    @Query("SELECT * FROM responses WHERE `key` = :key")
    suspend fun get(key: String): CachedResponse?

    @Upsert
    suspend fun upsert(response: CachedResponse)

    @Query("DELETE FROM responses WHERE `key` NOT IN (:keys) AND (fetchedAt IS NULL OR fetchedAt < :before)")
    suspend fun deleteExcept(keys: List<String>, before: Long)
}

@Dao
interface CountDao {
    @Query("SELECT * FROM counts WHERE id IN (:ids)")
    fun observe(ids: List<String>): Flow<List<StoredCount>>

    @Query("SELECT count FROM counts WHERE id = :id AND period = :period")
    suspend fun get(id: String, period: String): Double?

    @Query("SELECT * FROM counts WHERE id LIKE :widgetId || '/%'")
    suspend fun of(widgetId: String): List<StoredCount>

    /** All periods of one of them. */
    @Query("SELECT * FROM counts WHERE id = :id")
    suspend fun periods(id: String): List<StoredCount>

    @Upsert
    suspend fun upsert(count: StoredCount)

    @Upsert
    suspend fun upsert(counts: List<StoredCount>)
}

@Dao
interface AnswerDao {
    @Query("SELECT * FROM answers WHERE id IN (:ids)")
    fun observe(ids: List<String>): Flow<List<StoredAnswer>>

    @Query("SELECT * FROM answers")
    suspend fun all(): List<StoredAnswer>

    @Query("SELECT * FROM answers WHERE id LIKE :widgetId || '/%'")
    fun observe(widgetId: String): Flow<List<StoredAnswer>>

    @Query("SELECT body FROM answers WHERE id = :id")
    suspend fun get(id: String): String?

    @Upsert
    suspend fun upsert(answer: StoredAnswer)

    @Upsert
    suspend fun upsert(answers: List<StoredAnswer>)
}

@Dao
abstract class AccountDao {
    @Query("SELECT * FROM ai_accounts ORDER BY chosen DESC")
    abstract fun observeAll(): Flow<List<StoredAccount>>

    @Query("SELECT * FROM ai_accounts WHERE provider = :provider")
    abstract suspend fun get(provider: String): StoredAccount?

    @Query("SELECT * FROM ai_accounts ORDER BY chosen DESC LIMIT 1")
    abstract suspend fun chosen(): StoredAccount?

    @Upsert
    abstract suspend fun upsert(account: StoredAccount)

    @Query("UPDATE ai_accounts SET chosen = (SELECT MAX(chosen) FROM ai_accounts) + 1 WHERE provider = :provider")
    abstract suspend fun choose(provider: String)

    @Transaction
    open suspend fun upsertChosen(account: StoredAccount) {
        upsert(account)
        choose(account.provider)
    }

    @Query("UPDATE ai_accounts SET sealed = :sealed WHERE provider = :provider AND endpoint = :endpoint")
    abstract suspend fun setSealed(provider: String, endpoint: String, sealed: ByteArray)

    @Query("UPDATE ai_accounts SET model = :model WHERE provider = :provider")
    abstract suspend fun setModel(provider: String, model: String)

    @Query("DELETE FROM ai_accounts WHERE provider = :provider")
    abstract suspend fun delete(provider: String)
}

@Database(
    entities = [
        SavedWidget::class, SavedVersion::class, Placed::class,
        CachedResponse::class, StoredCount::class, StoredAnswer::class, StoredAccount::class,
    ],
    version = 4,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 3, to = 4)],
)
abstract class TesseraDatabase : RoomDatabase() {
    abstract fun widgets(): WidgetDao
    abstract fun placed(): PlacedDao
    abstract fun responses(): ResponseDao
    abstract fun counts(): CountDao
    abstract fun answers(): AnswerDao
    abstract fun accounts(): AccountDao

    companion object {
        /** Widgets became drawings, so they have new tables. The templates from before stay where they are, but nothing shows them. */
        val TO_DRAWINGS = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `widgets` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `json` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `versions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `widgetId` TEXT NOT NULL, `json` TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_versions_widgetId` ON `versions` (`widgetId`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `placed` (`appWidgetId` INTEGER NOT NULL, `widgetId` TEXT NOT NULL, PRIMARY KEY(`appWidgetId`))")
            }
        }
    }
}

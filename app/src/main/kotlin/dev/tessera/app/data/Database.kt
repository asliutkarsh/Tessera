package dev.tessera.app.data

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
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
    /** Whether the error is the source's fault. A phone without a connection says nothing about the site. */
    @ColumnInfo(defaultValue = "0") val failed: Boolean = false,
)

/** The count of one period of a counter. [period] is its first day, as an ISO date. */
@Entity(tableName = "counts", primaryKeys = ["id", "period"])
data class StoredCount(val id: String, val period: String, val count: Double)

/** One recorded point of a `chart.track`. */
@Entity(tableName = "points", primaryKeys = ["key", "at"])
data class StoredPoint(val key: String, val at: Long, val value: Double)

@Entity(tableName = "alerts")
data class StoredAlert(@PrimaryKey val key: String, val active: Boolean, val notifiedAt: Long?)

/** A key of the [Vault]. [sealed] can only be opened together with this name and host. */
@Entity(tableName = "secrets")
class StoredSecret(@PrimaryKey val name: String, val host: String, val sealed: ByteArray)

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

    @Query("DELETE FROM responses WHERE `key` NOT IN (:keys) AND (fetchedAt IS NULL OR fetchedAt < :before)")
    suspend fun deleteExcept(keys: List<String>, before: Long)
}

@Dao
interface CountDao {
    @Query("SELECT * FROM counts WHERE id IN (:ids)")
    fun observe(ids: List<String>): Flow<List<StoredCount>>

    @Query("SELECT count FROM counts WHERE id = :id AND period = :period")
    suspend fun get(id: String, period: String): Double?

    @Upsert
    suspend fun upsert(count: StoredCount)
}

@Dao
interface PointDao {
    @Query("SELECT * FROM points WHERE `key` IN (:keys) AND at >= :since ORDER BY at")
    fun observe(keys: List<String>, since: Long): Flow<List<StoredPoint>>

    /** Skipped when there is already a point less than [gap] before this one. */
    @Query(
        "INSERT OR REPLACE INTO points (`key`, at, value) SELECT :key, :at, :value " +
            "WHERE NOT EXISTS (SELECT 1 FROM points WHERE `key` = :key AND at > :at - :gap AND at <= :at)",
    )
    suspend fun add(key: String, at: Long, value: Double, gap: Long)

    @Query("DELETE FROM points WHERE at < :before OR `key` NOT IN (:keys)")
    suspend fun deleteExcept(keys: List<String>, before: Long)
}

@Dao
interface AlertDao {
    @Query("SELECT * FROM alerts WHERE `key` = :key")
    suspend fun get(key: String): StoredAlert?

    @Upsert
    suspend fun upsert(alert: StoredAlert)

    @Query("DELETE FROM alerts WHERE `key` NOT IN (:keys)")
    suspend fun deleteExcept(keys: List<String>)
}

@Dao
interface SecretDao {
    @Query("SELECT * FROM secrets ORDER BY name")
    fun observeAll(): Flow<List<StoredSecret>>

    @Query("SELECT * FROM secrets WHERE name = :name")
    suspend fun get(name: String): StoredSecret?

    @Upsert
    suspend fun upsert(secret: StoredSecret)

    @Query("DELETE FROM secrets WHERE name = :name")
    suspend fun delete(name: String)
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
        SavedTemplate::class, Placement::class, CachedResponse::class, StoredCount::class,
        StoredPoint::class, StoredAlert::class, StoredSecret::class, StoredAccount::class,
    ],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class TesseraDatabase : RoomDatabase() {
    abstract fun templates(): TemplateDao
    abstract fun placements(): PlacementDao
    abstract fun responses(): ResponseDao
    abstract fun counts(): CountDao
    abstract fun points(): PointDao
    abstract fun alerts(): AlertDao
    abstract fun secrets(): SecretDao
    abstract fun accounts(): AccountDao
}

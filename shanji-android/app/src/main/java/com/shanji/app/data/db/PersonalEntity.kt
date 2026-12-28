package com.shanji.app.data.db

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.shanji.app.data.PersonalStore
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "personal", primaryKeys = ["owner", "kind", "itemKey"])
data class PersonalEntity(
    val owner: String,
    val kind: String,
    val itemKey: String,
    val payload: String,
    val updatedAt: Long,
    val deleted: Int,
    val dirty: Int
)

@Dao
interface PersonalDao {
    @Query("SELECT * FROM personal WHERE owner = :owner ORDER BY updatedAt DESC, kind, itemKey")
    suspend fun list(owner: String): List<PersonalEntity>

    @Query("SELECT * FROM personal WHERE owner = :owner AND deleted=0 ORDER BY updatedAt DESC, kind, itemKey")
    fun observe(owner: String): Flow<List<PersonalEntity>>

    @Query("SELECT COUNT(*) FROM personal WHERE owner=:owner AND dirty=1")
    fun pending(owner: String): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(rows: List<PersonalEntity>)
}

/** Runs exactly once in Room's migration transaction, including accounts currently signed out. */
class PersonalMigration(private val context: Context) : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS personal (
            owner TEXT NOT NULL, kind TEXT NOT NULL, itemKey TEXT NOT NULL,
            payload TEXT NOT NULL, updatedAt INTEGER NOT NULL, deleted INTEGER NOT NULL,
            dirty INTEGER NOT NULL, PRIMARY KEY(owner, kind, itemKey))""")
        val legacy = context.getSharedPreferences("personal_book", Context.MODE_PRIVATE)
        for ((key, value) in legacy.all) {
            if (!key.startsWith("book:") || value !is String) continue
            val owner = key.removePrefix("book:")
            val rows = try { PersonalStore.legacy(owner, value) } catch (_: Exception) {
                // Keep unreadable preference bytes in place; never make the ledger itself unavailable.
                android.util.Log.w("Personal", "旧版手记无法解析，已保留原文件")
                continue
            }
            for (r in rows) db.execSQL(
                "INSERT OR IGNORE INTO personal VALUES(?,?,?,?,?,0,1)",
                arrayOf(owner, r.kind, r.itemKey, r.payload, r.updatedAt)
            )
        }
    }
}

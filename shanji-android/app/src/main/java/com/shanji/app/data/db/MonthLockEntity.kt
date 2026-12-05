package com.shanji.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * v1.26 账务底座（调研 §三 机会 4）：月结锁定（期末结账）。
 *
 * 只记一件事：**这个月是否已结账锁定**。锁定后该月账单不允许增删改；
 * 要改必须显式解锁，并在 [unlockTrail] 留下痕迹（对齐 Beancount.io 的 period lock + reopen trail）。
 * - 不做云同步：锁定是本机行为，同步它反而增加冲突面。
 */
@Entity(tableName = "month_lock")
data class MonthLockEntity(
    @PrimaryKey val ym: String,
    val lockedAt: Long,
    /** 解锁留痕：unlockAt;reason */
    val unlockTrail: String = ""
)

@Dao
interface MonthLockDao {

    @Query("SELECT * FROM month_lock WHERE ym = :ym")
    suspend fun find(ym: String): MonthLockEntity?

    @Query("SELECT COUNT(*) FROM month_lock")
    suspend fun count(): Int

    @Query("SELECT * FROM month_lock ORDER BY ym DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<MonthLockEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(e: MonthLockEntity)

    @Query("UPDATE month_lock SET unlockTrail = :trail WHERE ym = :ym")
    suspend fun markUnlocked(ym: String, trail: String)

    @Query("DELETE FROM month_lock WHERE ym = :ym")
    suspend fun delete(ym: String)

    @Query("DELETE FROM month_lock")
    suspend fun clear()
}
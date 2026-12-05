package com.shanji.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * v1.26 目标实体（调研 §三 机会 7）：把「我要存 5000」从一句自由文本变成可计算的数据。
 *
 * 进度口径：从 [createdAt] 起的累计结余（收入 − 支出，见 Ledger.summary），
 * 缺口 = target − 已存；有 [deadline] 时还能算出「每月需存多少」。
 * 只存本机，不进云同步（目标是个人的事，且同步会引入冲突）。
 */
@Entity(tableName = "goal")
data class GoalEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** 目标金额 */
    val target: Double,
    /** 截止日 yyyy-MM-dd；空串 = 不设期限 */
    val deadline: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    /** 1 = 已达成 */
    val done: Int = 0,
    val deleted: Int = 0
)

@Dao
interface GoalDao {

    @Query("SELECT * FROM goal WHERE deleted = 0 ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<GoalEntity>>

    @Query("SELECT * FROM goal WHERE deleted = 0 ORDER BY createdAt DESC")
    suspend fun listAll(): List<GoalEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: GoalEntity)

    @Query("UPDATE goal SET deleted = 1, updatedAt = :at WHERE id = :id")
    suspend fun softDelete(id: String, at: Long)
}
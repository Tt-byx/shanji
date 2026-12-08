package com.shanji.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BudgetDao {

    @Query("SELECT * FROM budgets WHERE deleted = 0")
    fun observeAll(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets WHERE deleted = 0")
    suspend fun listAll(): List<BudgetEntity>

    /** 含墓碑：同步 push 用，本地删除才能传播到其它设备（D4） */
    @Query("SELECT * FROM budgets")
    suspend fun listAllWithDeleted(): List<BudgetEntity>

    /** v1.34 未同步预算项数（口径同 AccountDao.countUnsyncedSince） */
    @Query("SELECT COUNT(*) FROM budgets WHERE deleted = 0 AND updatedAt > :since")
    suspend fun countUnsyncedSince(since: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(budget: BudgetEntity)

    @Query("UPDATE budgets SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    suspend fun softDelete(id: String, updatedAt: Long)

    @Query("SELECT * FROM budgets WHERE id = :id")
    suspend fun get(id: String): BudgetEntity?

    /** v1.39：同步时基校准后平移历史行（见 SyncManager.rebaseUpdatedAt） */
    @Query("UPDATE budgets SET updatedAt = updatedAt + :delta")
    suspend fun shiftUpdatedAt(delta: Long)
}

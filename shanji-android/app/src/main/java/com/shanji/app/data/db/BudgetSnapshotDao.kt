package com.shanji.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * 预算按月快照 DAO（A20）。
 * 只做「某月某目标取一条 / 写一条」，不做 Flow 观察——快照是查询时按需补的，
 * 界面上的预算仍是 BudgetStore 的实时值，快照只服务"看历史月/对比上月"。
 */
@Dao
interface BudgetSnapshotDao {

    @Query("SELECT * FROM budget_snapshot WHERE ym = :ym AND deleted = 0")
    suspend fun listByMonth(ym: String): List<BudgetSnapshotEntity>

    @Query("SELECT * FROM budget_snapshot WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): BudgetSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(snapshot: BudgetSnapshotEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(list: List<BudgetSnapshotEntity>)

    @Query("DELETE FROM budget_snapshot WHERE id = :id")
    suspend fun hardDelete(id: String)
}

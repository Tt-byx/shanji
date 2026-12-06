package com.shanji.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * v1.26 账务底座（调研 §三 机会 4）：对账差额复核队列。
 *
 * 一次对账产出一行：某个账户在某个月的「账面 vs 实际」差额。
 * - [kind]：balance_diff（账户级余额差额）/ missing_in_ledger（账单有账本无）/ amount_mismatch（金额不符）；
 *   当前实现只产出 balance_diff，其余留给导入流水后扩展。
 * - [status]：pending（待处理）/ accepted（已生成 adjust 对齐）/ ignored（用户标记为已知）；
 * - 差额不悄悄改数：只有用户点了「记一笔对账差额」才会写 adjust 账单。
 */
@Entity(
    tableName = "reconcile",
    indices = [Index("at"), Index("accountId")]
)
data class ReconcileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: String,
    val accountName: String,
    /** yyyy-MM，对账所属月份（按结账月末口径） */
    val ym: String,
    /** balance_diff | missing_in_ledger | amount_mismatch */
    val kind: String,
    /** 账面期望余额 */
    val expected: Double,
    /** 用户填的实际余额 */
    val actual: Double,
    /** actual - expected，正数 = 实际比账面多 */
    val diff: Double,
    /** pending | accepted | ignored */
    val status: String = "pending",
    val note: String = "",
    val at: Long
)

@Dao
interface ReconcileDao {

    @Insert
    suspend fun insert(e: ReconcileEntity): Long

    @Query("SELECT * FROM reconcile ORDER BY at DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ReconcileEntity>

    @Query("SELECT * FROM reconcile WHERE status = :status ORDER BY at DESC LIMIT :limit")
    suspend fun byStatus(status: String, limit: Int): List<ReconcileEntity>

    /**
     * 待复核历史可能越积越多，一次全读会把内存和首帧拖垮。
     *
     * v1.34 深翻页优化：原来的 LIMIT/OFFSET 在 offset 很大时要先扫过前面所有行，
     * 数据量上来后越翻越慢；现在用 `(at,id)` 键集游标——只取"排在游标之后"的行，
     * 每页代价恒定。id 是自增主键，at 相同时靠 id 保证顺序稳定、不重不漏。
     */
    @Query(
        "SELECT * FROM reconcile WHERE status = :status AND (at < :at OR (at = :at AND id < :id)) " +
            "ORDER BY at DESC, id DESC LIMIT :limit"
    )
    suspend fun byStatusBefore(status: String, at: Long, id: Long, limit: Int): List<ReconcileEntity>

    /** 队列真实总数：分页后界面上的「N 条」和「还有多少」不能只靠当前列表长度猜。 */
    @Query("SELECT COUNT(*) FROM reconcile WHERE status = :status")
    suspend fun countByStatus(status: String): Int

    @Query("UPDATE reconcile SET status = :status WHERE id = :id")
    suspend fun setStatus(id: Long, status: String): Int

    @Query("SELECT COUNT(*) FROM reconcile WHERE status = 'pending'")
    suspend fun countPending(): Int

    /** v1.32 P2：本月复核率 = 已处理 / 本月总条数 */
    @Query("SELECT COUNT(*) FROM reconcile WHERE ym = :ym")
    suspend fun countByYm(ym: String): Int

    @Query("SELECT COUNT(*) FROM reconcile WHERE ym = :ym AND status = :status")
    suspend fun countByYmStatus(ym: String, status: String): Int

    @Query("DELETE FROM reconcile")
    suspend fun clear()
}

/** 对账计算：账面期望 vs 用户填的实际余额（纯函数，便于测试） */
object ReconcileMath {
    data class Result(val expected: Double, val actual: Double, val diff: Double) {
        val matched: Boolean get() = kotlin.math.abs(diff) < 0.005
    }

    /**
     * expected 用 [com.shanji.app.data.Ledger.accountBalance] 的全量口径（含历史与 adjust），
     * actual 是用户在银行/支付宝里看到的当前余额——两者口径必须都是「现在」。
     */
    fun check(expected: Double, actual: Double): Result {
        val diff = com.shanji.app.data.round2(actual - expected)
        return Result(expected, actual, diff)
    }
}
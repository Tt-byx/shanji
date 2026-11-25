package com.shanji.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * 某类型某时间段的笔数与总额（A14）。
 * Room 支持把 SELECT 的列直接映射成自定义 POJO——统计页不用再整表重读、在内存里累加。
 * 无行时 COUNT(*) = 0、SUM 为 NULL，所以 SQL 侧用 COALESCE 兜成 0，这里不用再判空。
 * count 用 Int：单月笔数量级远小于 21 亿，用 Int 够且省内存。
 */
data class AmountAgg(val count: Int, val total: Double)

/**
 * 按分类聚合的一行（A14）：key 是分类 key，total 金额、count 笔数。
 * 让 SQLite 做 GROUP BY，替代「读全表 → groupBy → sumOf」的整表映射。
 */
data class CategoryAgg(val key: String, val total: Double, val count: Int)

@Dao
interface TxDao {

    /* 活跃账单（未软删），按时间倒序 */
    @Query("SELECT * FROM txs WHERE deleted = 0 ORDER BY ts DESC")
    fun observeAll(): Flow<List<TxEntity>>

    @Query("SELECT * FROM txs WHERE deleted = 0 ORDER BY ts DESC")
    suspend fun listAll(): List<TxEntity>

    @Query("SELECT COUNT(*) FROM txs WHERE deleted = 0")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<TxEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(tx: TxEntity)

    @Update
    suspend fun update(tx: TxEntity)

    /* 软删：留墓碑供云同步传播，避免 pull 把删除的账单复活 */
    @Query("UPDATE txs SET deleted = 1, dirty = 1, updatedAt = :updatedAt WHERE id = :id")
    suspend fun delete(id: String, updatedAt: Long)

    @Query("UPDATE txs SET deleted = 1, dirty = 1, updatedAt = :updatedAt WHERE deleted = 0")
    suspend fun softClear(updatedAt: Long)

    /* 撤销软删（A7）：墓碑置回活跃；dirty=1 让「删除的回滚」也走云同步传播，避免其它设备还留着删除态 */
    @Query("UPDATE txs SET deleted = 0, dirty = 1, updatedAt = :updatedAt WHERE id = :id")
    suspend fun restore(id: String, updatedAt: Long)

    /* 批量软删（A7 导入撤销 / v1.21 多选删除）：只动给定 id，留墓碑供云同步传播，其余账单不受影响。
     * v1.21 直接复用这条，不重复声明同签名方法；这里故意不加 `AND deleted = 0`：
     * 对已经软删的行再删一次是幂等的，顺便把 updatedAt 刷成新值，墓碑照样能传播到其它设备。 */
    @Query("UPDATE txs SET deleted = 1, dirty = 1, updatedAt = :updatedAt WHERE id IN (:ids)")
    suspend fun deleteMany(ids: List<String>, updatedAt: Long)

    /* 批量改分类（v1.21 多选改分类）：一条 UPDATE 收口，避免 N 次写库 + N 次失效通知。
     * dirty=1 / updatedAt 与单条 update 语义一致，保证云同步能传播；
     * `AND deleted = 0` 避免把墓碑行改成"改了分类的删除行"（无意义，还会白推一次）。
     * 注意：批量 SQL 按行区分不了 type，收入/支出混选时分类集由调用方负责对齐（见 TxStore.setCategory 注释）。 */
    @Query("UPDATE txs SET category = :category, dirty = 1, updatedAt = :updatedAt WHERE id IN (:ids) AND deleted = 0")
    suspend fun setCategoryMany(ids: List<String>, category: String, updatedAt: Long)

    /* 批量改账户（v1.21 多选改账户）：只动 accountId（付款/进账那一侧），不碰 transfer 的 toAccountId */
    @Query("UPDATE txs SET accountId = :accountId, dirty = 1, updatedAt = :updatedAt WHERE id IN (:ids) AND deleted = 0")
    suspend fun setAccountMany(ids: List<String>, accountId: String, updatedAt: Long)

    @Query("DELETE FROM txs")
    suspend fun clear()

    /* 同步相关 */
    @Query("SELECT * FROM txs WHERE dirty = 1")
    suspend fun listDirty(): List<TxEntity>

    @Query("UPDATE txs SET dirty = 0 WHERE id IN (:ids)")
    suspend fun clearDirty(ids: List<String>)

    @Query("SELECT * FROM txs WHERE id = :id")
    suspend fun get(id: String): TxEntity?

    @Query("SELECT * FROM txs WHERE ts >= :fromTs AND ts < :toTs AND deleted = 0 ORDER BY ts DESC")
    suspend fun queryByRange(fromTs: Long, toTs: Long): List<TxEntity>

    /* ---------------- A14：聚合与分页 ----------------
     * 原来统计页每次写库都要「整表重读 + 在内存里 filter/groupBy」，账单上万后是 O(n) 的每帧成本，
     * 而且大多数行根本不在当前时间段内。把过滤、求和、分组下推给 SQLite，只回一个小结果。
     * 注意：这里是按 type 精确查（expense/income），adjust（对账差额）天然不会混进收支统计。 */

    /* 某类型某时间段的笔数 + 总额（统计页顶部的本月支出/收入） */
    @Query("SELECT COUNT(*) AS count, COALESCE(SUM(amount),0) AS total FROM txs WHERE deleted = 0 AND type = :type AND ts >= :fromTs AND ts < :toTs")
    suspend fun sumByType(type: String, fromTs: Long, toTs: Long): AmountAgg

    /* 某时间段支出按分类聚合（分类占比/排行），一条 GROUP BY 替代全表映射。
     * 注意别名必须加反引号：key 是 SQLite 保留字，裸写会让 Room 的 SQL 解析器直接报语法错。 */
    @Query("SELECT category AS `key`, COALESCE(SUM(amount),0) AS total, COUNT(*) AS count FROM txs WHERE deleted = 0 AND type = 'expense' AND ts >= :fromTs AND ts < :toTs GROUP BY category")
    suspend fun sumByCategory(fromTs: Long, toTs: Long): List<CategoryAgg>

    /* 分页（列表页按需取页，不再一次载入全部历史）：先按 ts DESC 排好再切 LIMIT/OFFSET，
     * 同一 ts 的行顺序交给 SQLite 的稳定扫描顺序，offset 翻页不会因为 ts 相同而乱跳。 */
    @Query("SELECT * FROM txs WHERE deleted = 0 ORDER BY ts DESC LIMIT :limit OFFSET :offset")
    suspend fun page(limit: Int, offset: Int): List<TxEntity>
}

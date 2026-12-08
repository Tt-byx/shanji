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

@Dao
interface TxDao {

    /* 活跃账单（未软删），按时间倒序 */
    @Query("SELECT * FROM txs WHERE deleted = 0 ORDER BY ts DESC")
    fun observeAll(): Flow<List<TxEntity>>

    @Query("SELECT * FROM txs WHERE deleted = 0 ORDER BY ts DESC")
    suspend fun listAll(): List<TxEntity>

    /** v1.39：重传回滚用——含墓碑的全部行（标脏会把墓碑也抬时间戳，回滚要一起还原） */
    @Query("SELECT * FROM txs")
    suspend fun listAllWithDeleted(): List<TxEntity>

    /** v1.38：按 id 批量取（同步清脏前复核 updatedAt 用），避免拿过期 id 快照清掉新改动 */
    @Query("SELECT * FROM txs WHERE id IN (:ids)")
    suspend fun listByIds(ids: List<String>): List<TxEntity>

    @Query("SELECT COUNT(*) FROM txs WHERE deleted = 0")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<TxEntity>)

    /**
     * v1.39：导入路径专用——同 id 已存在时**保留本地那行**（IGNORE）。
     *
     * 原来 addAll 走 REPLACE：CSV / 分享导入里若撞上已有 id（内容指纹相同的同一笔），
     * 会整行覆盖用户手改过的备注、分类、手续费，还会带着 updatedAt=now 反向推上云端。
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(list: List<TxEntity>)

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

    /**
     * v1.33：预消费提示要标「含 N 笔未同步账单」。
     * 只需要计数，不能复用 listDirty() 把整行都读出来——记账弹层每次打开都查一次，
     * 账单上万时整表映射成对象的代价远大于一个 COUNT。
     */
    @Query("SELECT COUNT(*) FROM txs WHERE dirty = 1")
    suspend fun countDirty(): Int

    /**
     * v1.33：预消费提示用——只数**还会出现在账本里**的未同步行。
     *
     * 软删墓碑也是 dirty=1（删除要同步给云端），但它已经不是"账单"，算进"含 N 笔未同步账单"
     * 会让用户看到一笔根本不存在的账单。所以这里显式排除 deleted=1。
     */
    @Query("SELECT COUNT(*) FROM txs WHERE dirty = 1 AND deleted = 0")
    suspend fun countDirtyActive(): Int

    @Query("UPDATE txs SET dirty = 0 WHERE id IN (:ids)")
    suspend fun clearDirty(ids: List<String>)

    /**
     * v1.34.1：把本机全部账单（含墓碑）重新标为待同步。
     *
     * 为什么需要：数据库文件级恢复/换机/云端被清空后，行上仍保留 dirty=0，
     * 普通同步只推脏行，于是永远「推送 0」，而云端也确实是空的。
     * 这里只改同步标记与时间，不动内容、不删行；随后统一按 LWW 推送，
     * 云端已有的同 id 行由更新时间裁决，本机数据不会丢。
     */
    @Query("UPDATE txs SET dirty = 1, updatedAt = :updatedAt")
    suspend fun markAllDirty(updatedAt: Long)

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

    /** v1.39：同步时基校准后平移历史行（见 SyncManager.rebaseUpdatedAt） */
    @Query("UPDATE txs SET updatedAt = updatedAt + :delta")
    suspend fun shiftUpdatedAt(delta: Long)

    /** v1.39：重传失败时回滚被抬高的 updatedAt（onlyDirty=false 时连 dirty 一起还原） */
    @Query("UPDATE txs SET updatedAt = :updatedAt, dirty = :dirty WHERE id = :id")
    suspend fun restoreSyncState(id: String, updatedAt: Long, dirty: Int)

    /** v1.39：LWW 平局且内容不同 → 标脏并抬时间戳重推，让下一轮同步确定地分出胜负 */
    @Query("UPDATE txs SET dirty = 1, updatedAt = :updatedAt WHERE id = :id")
    suspend fun markDirtyRepush(id: String, updatedAt: Long)
}

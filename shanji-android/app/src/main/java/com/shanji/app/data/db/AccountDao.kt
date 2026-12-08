package com.shanji.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {

    @Query("SELECT * FROM accounts WHERE deleted = 0 ORDER BY sortOrder ASC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE deleted = 0 ORDER BY sortOrder ASC")
    suspend fun listAll(): List<AccountEntity>

    /** 含墓碑：同步 push 用，本地删除才能传播到其它设备（D4） */
    @Query("SELECT * FROM accounts")
    suspend fun listAllWithDeleted(): List<AccountEntity>

    @Query("SELECT COUNT(*) FROM accounts WHERE deleted = 0")
    suspend fun count(): Int

    /**
     * v1.34 未同步账户数：上次成功同步之后本地又改过的活跃行。
     * updatedAt 与 lastSyncAt 都走 SyncClock 的同一时基，所以可以直接比大小。
     */
    @Query("SELECT COUNT(*) FROM accounts WHERE deleted = 0 AND updatedAt > :since")
    suspend fun countUnsyncedSince(since: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<AccountEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(account: AccountEntity)

    @Update
    suspend fun update(account: AccountEntity)

    // v1.38：清默认必须同时写 updatedAt——否则旧默认账户行仍是老时间，push 到服务端被
    // LWW 拒收，服务端保留旧默认=1、新默认也=1（两个默认账户）。
    @Query("UPDATE accounts SET isDefault = 0, updatedAt = :updatedAt WHERE deleted = 0")
    suspend fun clearDefault(updatedAt: Long)

    @Query("UPDATE accounts SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    suspend fun softDelete(id: String, updatedAt: Long)

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun get(id: String): AccountEntity?

    @Query("UPDATE accounts SET isDefault = 1, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setDefault(id: String, updatedAt: Long)

    /**
     * v1.39：切换默认账户必须一个事务。原来 clearDefault + setDefault 是两条独立 SQL，
     * 中间被杀/异常就变成"全部 isDefault=0" → defaultId() 退化成排序第一条，
     * 记账默认账户悄悄漂到微信上（用户不会察觉，只会在某天发现记错账户）。
     */
    @androidx.room.Transaction
    suspend fun switchDefault(id: String, now: Long) {
        clearDefault(now)
        setDefault(id, now)
    }

    /** v1.39：新账户排序号取库里的 MAX。原来读 Compose 状态列表，冷启动未回流时是 0，会撞第一条 */
    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM accounts")
    suspend fun maxSortOrder(): Int

    /** v1.39：同步时基校准后平移历史行，让本地 updatedAt 与服务端同源（见 SyncManager.rebaseUpdatedAt） */
    @Query("UPDATE accounts SET updatedAt = updatedAt + :delta")
    suspend fun shiftUpdatedAt(delta: Long)
}

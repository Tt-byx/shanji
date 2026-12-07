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
}

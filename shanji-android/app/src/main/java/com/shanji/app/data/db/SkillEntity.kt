package com.shanji.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Agent 技能 / Playbook（v1.29，调研 §三 机会 5）。
 *
 * 技能 = 「触发条件 + 执行方式 + 输出格式」的可复用流程，分两种：
 * - page：直接打开已经做好的专用页（月度复盘 / 订阅体检 / 导入后对账），点一下就跑；
 * - agent：一段提示词，点一下切到 AI 页自动发出去，由服务端 tool loop 多步执行。
 *
 * 为什么不做「结构化 DAG」：技能的价值在**可复用 + 可分享**，不在编排语法；
 * 把自然语言压缩成工具序列的成本远高于收益，而且一旦模型升级，硬编码的序列反而先坏。
 */
@Entity(
    tableName = "skill",
    indices = [Index("source"), Index("sortOrder")]
)
data class SkillEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** 一个字符的图标（emoji），列表里比图标字体轻 */
    val icon: String = "✨",
    val desc: String = "",
    /** page | agent */
    val kind: String,
    /** kind=page 时的目标页：monthly_review / recurring / reconcile ...；agent 留空 */
    val route: String = "",
    /** kind=agent 时发给 AI 的提示词 */
    val prompt: String = "",
    /** builtin（内置）/ user（自己建）/ shared（导入别人分享的） */
    val source: String = "user",
    /** 触发条件的原文，原样保留给用户看（「每月 1 号给我上月复盘」） */
    val trigger: String = "",
    val enabled: Int = 1,
    val sortOrder: Int = 100,
    val runCount: Int = 0,
    val lastRunAt: Long = 0,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Int = 0
)

@Dao
interface SkillDao {

    @Query("SELECT * FROM skill WHERE deleted = 0 ORDER BY sortOrder ASC, createdAt ASC")
    fun observeAll(): Flow<List<SkillEntity>>

    /** REPLACE 而不是纯 INSERT：内置技能同步/启停回写都会命中同一个主键 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: SkillEntity)

    @Query("UPDATE skill SET deleted = 1, updatedAt = :at WHERE id = :id")
    suspend fun softDelete(id: String, at: Long)

    @Query("UPDATE skill SET enabled = :enabled, updatedAt = :at WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Int, at: Long)

    /** 记一次执行：运行次数 + 上次时间（给「用得多 = 常用技能」排序留数据） */
    @Query("UPDATE skill SET runCount = runCount + 1, lastRunAt = :at WHERE id = :id")
    suspend fun markRun(id: String, at: Long)

    @Query("SELECT COUNT(*) FROM skill WHERE id = :id")
    suspend fun exists(id: String): Int

    @Query("SELECT * FROM skill WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SkillEntity?
}
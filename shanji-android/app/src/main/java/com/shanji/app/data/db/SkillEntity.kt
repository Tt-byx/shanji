package com.shanji.app.data.db

import androidx.room.ColumnInfo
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
    val deleted: Int = 0,
    /**
     * 每天自动执行时刻（schedHour=-1 表示没设定时）。
     *
     * 为什么时刻放在技能行上而不是单独一张表：一个技能最多一条定时规则，
     * 拆表只会多一次 join；「关掉定时」用 -1 表达，也不需要删行。
     *
     * @ColumnInfo(defaultValue) 必须和 MIGRATION_13_14 的 DEFAULT 一致：
     * Room 会把实体声明的默认值和迁移后的实际 schema 对比，缺了这行升级就报校验失败。
     */
    @ColumnInfo(defaultValue = "-1") val schedHour: Int = -1,
    @ColumnInfo(defaultValue = "0") val schedMinute: Int = 0
)

@Dao
interface SkillDao {

    @Query("SELECT * FROM skill WHERE deleted = 0 ORDER BY sortOrder ASC, createdAt ASC")
    fun observeAll(): Flow<List<SkillEntity>>

    /**
     * 一次性取当前技能列表（闹钟重排用）。
     *
     * 为什么不用 observeAll().first()：重排只关心「此刻该挂哪些闹钟」，
     * Flow 需要额外拉一个 CoroutineScope 并处理收集生命周期；一次性查询语义更直白。
     */
    @Query("SELECT * FROM skill WHERE deleted = 0")
    suspend fun listAll(): List<SkillEntity>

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

    /**
     * 设定/关闭每天自动执行：hour=-1 表示关闭。
     * 只改定时两列，不碰文案与启停——用户设置是用户的，内置技能同步不能覆盖它。
     */
    @Query("UPDATE skill SET schedHour = :h, schedMinute = :m, updatedAt = :at WHERE id = :id")
    suspend fun setSchedule(id: String, h: Int, m: Int, at: Long)

    @Query("SELECT COUNT(*) FROM skill WHERE id = :id")
    suspend fun exists(id: String): Int

    @Query("SELECT * FROM skill WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SkillEntity?
}
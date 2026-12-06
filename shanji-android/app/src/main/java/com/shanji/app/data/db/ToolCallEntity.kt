package com.shanji.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * v1.25 工具调用审计日志（调研 §四 地基 D）。
 *
 * 只记一件事：**模型在何时、用哪个工具、拿什么参数、动了什么、结果如何**。
 * - [rawArgs] 是模型给的原始参数（JSON 字符串），[execArgs] 是实际执行参数——
 *   两者不同就说明 schema 校验/客户端收口改过参数，这一点是排查幻觉的关键；
 * - [affectedAmount] 只对写类工具有意义（add_tx / update_tx / set_budget）；
 * - [undoHandle] 复用已有 UndoStore 的句柄，没有就是空串；
 * - [userDecision]：pending（待确认）/ accepted（已采纳）/ rejected（已驳回）/ auto（自动执行，读类）
 *   / undone（用户撤销了这次执行）。
 *
 * 为什么不存原文、不存备注：审计是为了「可追溯」，不是为了存隐私；
 * 摘要截断到 200 字，够定位即可。
 */
@Entity(
    tableName = "tool_calls",
    indices = [Index("at"), Index("conversationId"), Index("toolName")]
)
data class ToolCallEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 模型给的 tool_call id（call_xxx）；老 #ACT# 路径为空 */
    val toolCallId: String,
    val conversationId: String,
    /** query_tx / trend / add_tx / set_budget / update_tx / delete_tx / subscribe_scan */
    val toolName: String,
    /** 模型给的原始参数（JSON） */
    val rawArgs: String,
    /** 实际执行参数（JSON，已收口） */
    val execArgs: String,
    /** 结果摘要，≤200 字 */
    val resultSummary: String,
    /** 影响金额；无则 0 */
    val affectedAmount: Double = 0.0,
    /** 可撤销句柄；无则空串 */
    val undoHandle: String = "",
    /** pending | accepted | rejected | auto */
    val userDecision: String = "auto",
    val at: Long,
    /** yyyy-MM，按自然月统计 */
    val ym: String
)

@Dao
interface ToolCallDao {

    @Insert
    suspend fun insert(e: ToolCallEntity): Long

    @Query("SELECT * FROM tool_calls ORDER BY at DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ToolCallEntity>

    /** v1.22 Agent 待办：所有 userDecision=pending 的工具调用，按时间倒序 */
    @Query("SELECT * FROM tool_calls WHERE userDecision = 'pending' ORDER BY at DESC LIMIT :limit")
    suspend fun recentPending(limit: Int): List<ToolCallEntity>

    @Query("SELECT COUNT(*) FROM tool_calls WHERE ym = :ym")
    suspend fun countMonth(ym: String): Int

    @Query("SELECT COUNT(*) FROM tool_calls WHERE ym = :ym AND userDecision = 'accepted'")
    suspend fun countAcceptedMonth(ym: String): Int

    /** 同一会话的最近调用（AI 记忆页用） */
    @Query("SELECT * FROM tool_calls WHERE conversationId = :cid ORDER BY at DESC LIMIT :limit")
    suspend fun byConversation(cid: String, limit: Int): List<ToolCallEntity>

    @Query("DELETE FROM tool_calls")
    suspend fun clear()

    /**
     * v1.25：用户点了确认/取消后回填「用户决定」。
     * 用 `ORDER BY at DESC LIMIT 1` 定位——同一时刻界面上只会有一个待确认弹窗，
     * 所以「最近一条 pending」就是用户刚处理的那条（比存句柄简单，也不会记错批次）。
     */
    @Query(
        "UPDATE tool_calls SET userDecision = :decision " +
            "WHERE id = (SELECT id FROM tool_calls WHERE userDecision = 'pending' ORDER BY at DESC LIMIT 1)"
    )
    suspend fun decideLatestPending(decision: String): Int

    /** v1.22 Agent 待办：按 id 改「用户决定」（待办页采纳/驳回用） */
    @Query("UPDATE tool_calls SET userDecision = :decision WHERE id = :id")
    suspend fun decide(id: Long, decision: String): Int

    /**
     * v1.29：按模型给的 tool_call id 回填决定。
     *
     * 用户点了「撤销」就是在说"这次工具执行我不要了"——审计行必须跟着变，
     * 否则「工具调用可追溯率 100%」在撤销路径上就断了（行还留在 accepted，真相却已被推翻）。
     */
    @Query("UPDATE tool_calls SET userDecision = :decision WHERE toolCallId = :callId AND toolCallId != ''")
    suspend fun decideByCallId(callId: String, decision: String): Int
}
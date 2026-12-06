package com.shanji.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * AI 建议留痕（v1.22 N3「可纠正」的可验证版）。
 *
 * 只记一件事：**AI 当时说是什么，用户最后改成了什么**。
 * - [suggested] / [finalValue] 都是分类 key；相等即采纳（accepted=true）；
 * - [fieldName] 区分这一行记的是什么维度：category（分类）| direction（方向）；两件事互不干扰，
 *   所以同一次保存可能各记一行——调研 §七 要求「方向准确率单列统计」，分母必须干净；
 * - [source] 区分来源：parse（一句话记账）/ vision（截图）/ classify（批量归类）/ chat（对话记账）；
 * - 不存原文、不存备注：留痕页只需要"建议 vs 结果"，存多了反而是隐私负担；
 * - 不做云同步：这是本机行为数据，丢了也只是统计少几条，同步它反而增加冲突面。
 */
@Entity(
    tableName = "ai_suggestions",
    indices = [Index("at"), Index("merchant")]
)
data class AiSuggestionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val merchant: String,
    val amount: Double,
    /** category（分类建议，v1.22）/ direction（收支方向建议，v1.27.3）；预留给以后的金额/账户建议 */
    val fieldName: String = "category",
    val suggested: String,
    val finalValue: String,
    val accepted: Boolean,
    /** parse | vision | classify | chat */
    val source: String,
    val txId: String = "",
    val at: Long,
    /** yyyy-MM，按自然月统计采纳率 */
    val ym: String
)

@Dao
interface AiSuggestionDao {

    @Insert
    suspend fun insert(e: AiSuggestionEntity): Long

    // 留痕页的行渲染只认分类 key（catLabel），所以列表只要 category 维度
    @Query("SELECT * FROM ai_suggestions WHERE fieldName = 'category' ORDER BY at DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<AiSuggestionEntity>

    // 分类采纳率：只数 category 行，方向行不能混进分母（否则两个指标互相污染）
    @Query("SELECT COUNT(*) FROM ai_suggestions WHERE ym = :ym AND fieldName = 'category'")
    suspend fun countMonth(ym: String): Int

    @Query("SELECT COUNT(*) FROM ai_suggestions WHERE ym = :ym AND fieldName = 'category' AND accepted = 1")
    suspend fun countAcceptedMonth(ym: String): Int

    // 方向准确率（v1.27.3，调研 §七「方向准确率单列统计」）：fieldName = 'direction'
    @Query("SELECT COUNT(*) FROM ai_suggestions WHERE ym = :ym AND fieldName = :field")
    suspend fun countByFieldMonth(ym: String, field: String): Int

    @Query("SELECT COUNT(*) FROM ai_suggestions WHERE ym = :ym AND fieldName = :field AND accepted = 1")
    suspend fun countAcceptedByFieldMonth(ym: String, field: String): Int

    @Query("DELETE FROM ai_suggestions")
    suspend fun clear()
}

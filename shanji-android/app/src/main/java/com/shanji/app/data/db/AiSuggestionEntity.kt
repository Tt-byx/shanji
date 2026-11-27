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
    /** 目前只有 "category"；预留给以后的金额/账户建议 */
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

    @Query("SELECT * FROM ai_suggestions ORDER BY at DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<AiSuggestionEntity>

    @Query("SELECT * FROM ai_suggestions WHERE ym = :ym ORDER BY at DESC")
    suspend fun byMonth(ym: String): List<AiSuggestionEntity>

    @Query("SELECT COUNT(*) FROM ai_suggestions WHERE ym = :ym")
    suspend fun countMonth(ym: String): Int

    @Query("SELECT COUNT(*) FROM ai_suggestions WHERE ym = :ym AND accepted = 1")
    suspend fun countAcceptedMonth(ym: String): Int

    @Query("SELECT * FROM ai_suggestions WHERE merchant = :merchant ORDER BY at DESC LIMIT :limit")
    suspend fun byMerchant(merchant: String, limit: Int): List<AiSuggestionEntity>

    @Query("DELETE FROM ai_suggestions")
    suspend fun clear()
}

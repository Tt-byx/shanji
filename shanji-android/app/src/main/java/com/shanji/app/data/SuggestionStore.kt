package com.shanji.app.data

import android.content.Context
import com.shanji.app.data.db.AiSuggestionEntity
import com.shanji.app.data.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth

/**
 * AI 建议留痕的读写封装（N3）。
 *
 * 记录时机必须是**用户最终保存之后**：AI 说 dining、用户改成 shopping 再保存，
 * 记下来的才是 (dining → shopping, accepted=false)。如果在 AI 回填时就记，
 * 用户后面改了什么根本不知道，这个表就失去意义。
 */
object SuggestionStore {

    /**
     * 留痕专用 scope：调用点常常在「保存后立刻关闭弹层」的路径上，
     * 用页面/弹层的 rememberCoroutineScope 会随组合销毁被取消，记录直接丢。
     * 这里用 App 级 scope（与 ChatStreamManager 同理），不持有 Activity。
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 即发即忘版：记账弹层保存后调用（弹层马上关闭也不能丢记录）。 */
    fun recordAsync(
        context: Context,
        merchant: String,
        amount: Double,
        suggested: String,
        finalValue: String,
        source: String,
        txId: String = "",
        /** category（分类建议）| direction（收支方向建议，v1.27.3 单列统计方向准确率） */
        fieldName: String = "category"
    ) {
        val app = context.applicationContext
        scope.launch {
            record(app, merchant, amount, suggested, finalValue, source, txId, fieldName)
        }
    }

    /** 记一条。失败静默（留痕只是统计，不能因为它打断保存）。 */
    suspend fun record(
        context: Context,
        merchant: String,
        amount: Double,
        suggested: String,
        finalValue: String,
        source: String,
        txId: String = "",
        fieldName: String = "category"
    ) = withContext(Dispatchers.IO) {
        if (suggested.isBlank() || finalValue.isBlank()) return@withContext
        runCatching {
            val now = System.currentTimeMillis()
            AppDatabase.getInstance(context).aiSuggestionDao().insert(
                AiSuggestionEntity(
                    merchant = merchant.take(30),
                    amount = round2(amount),
                    fieldName = fieldName,
                    suggested = suggested,
                    finalValue = finalValue,
                    accepted = suggested == finalValue,
                    source = source,
                    txId = txId,
                    at = now,
                    ym = YearMonth.now().toString()
                )
            )
        }
    }

    /** 当月 (总数, 采纳数) */
    suspend fun monthStats(context: Context, ym: String = YearMonth.now().toString()): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val dao = AppDatabase.getInstance(context).aiSuggestionDao()
                dao.countMonth(ym) to dao.countAcceptedMonth(ym)
            }.getOrDefault(0 to 0)
        }

    /**
     * 当月方向准确率 (AI 判过的条数, 判对的条数)。
     *
     * 调研 §七 把方向单列的理由：记成"收入"的支出会让整月收支全歪，比分类错严重得多，
     * 不能用分类采纳率掩盖。分母只含 AI 真给过方向的那几次保存。
     */
    suspend fun directionStats(context: Context, ym: String = YearMonth.now().toString()): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val dao = AppDatabase.getInstance(context).aiSuggestionDao()
                dao.countByFieldMonth(ym, "direction") to dao.countAcceptedByFieldMonth(ym, "direction")
            }.getOrDefault(0 to 0)
        }

    suspend fun recent(context: Context, limit: Int = 20): List<AiSuggestionEntity> =
        withContext(Dispatchers.IO) {
            runCatching { AppDatabase.getInstance(context).aiSuggestionDao().recent(limit) }
                .getOrDefault(emptyList())
        }

    suspend fun clear(context: Context) = withContext(Dispatchers.IO) {
        runCatching { AppDatabase.getInstance(context).aiSuggestionDao().clear() }
    }
}

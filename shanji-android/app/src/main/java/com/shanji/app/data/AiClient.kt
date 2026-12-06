package com.shanji.app.data

import android.content.Context
import android.os.SystemClock
import com.shanji.app.data.net.AI_ERROR_BUSY
import com.shanji.app.data.net.AiApi
import com.shanji.app.data.net.AiChatMsg
import com.shanji.app.data.net.AiChatReq
import com.shanji.app.data.net.AiClassifyItem
import com.shanji.app.data.net.AiClassifyRec
import com.shanji.app.data.net.AiClassifyReq
import com.shanji.app.data.net.AiDupCand
import com.shanji.app.data.net.AiDupVerdict
import com.shanji.app.data.net.AiDuplicateScanReq
import com.shanji.app.data.net.AiInsightReq
import com.shanji.app.data.net.AiParseData
import com.shanji.app.data.net.AiParseReq
import com.shanji.app.data.net.AiSearchPlan
import com.shanji.app.data.net.AiSearchPlanReq
import com.shanji.app.data.net.AiToolAuditRow
import com.shanji.app.data.net.AiToolHealthData
import com.shanji.app.data.net.AiVisionReq
import com.shanji.app.data.net.ApiFactory
import com.shanji.app.data.net.SubscribeScanReq
import com.shanji.app.data.net.SubscribeScanItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AI 业务失败（服务端 code != 0）：带上机器可读的 errorCode（限流时为 "AI_BUSY"）。
 * message 和以前一样已经过 SyncManager.friendlyError 翻成人话；
 * 新增这个类型只是让 UI 能结构化判定「AI 忙」（catch AiCallException 看 errorCode），
 * 不必再靠 msg.contains("频繁") 猜文案（A-09：文案一改就失效）。
 * 它仍是 Exception 子类，原有 catch (e: Exception) 全部兜得住。
 */
class AiCallException(message: String, val errorCode: String? = null) : Exception(message) {
    /** 是不是「AI 正忙」（服务端信号量满或上游限流）：UI 可据此显示降级提示，不必再看文案 */
    val isBusy: Boolean get() = errorCode == AI_ERROR_BUSY
}

/**
 * AI 中转客户端（服务器持 GLM key）。
 * AI 接口免登录（除云同步外全功能可用）：登录了就带 token，没登录不带。
 * 所有异常统一过 SyncManager.friendlyError，抛出的 message 已是人话。
 * 每次调用计入 AiUsage（我的页「AI 助手」可查本月调用/失败/分端点耗时）。
 */
object AiClient {

    private fun bearer(context: Context): String? =
        SyncManager.token(context)?.let { "Bearer $it" }

    /**
     * 失败收口：文案统一过 friendlyError 翻人话，errorCode 原样透传。
     * 注意限流（429）走的是 HTTP 状态码，Retrofit 会抛 HttpException 而不是返回 DTO，
     * errorCode 在错误响应体 JSON 里；而 errorBody 只能读一次，所以这里自己读一遍，
     * 有服务端人话 message 就直接用，读不到再交回 friendlyError 按状态码兜底。
     */
    private fun failed(t: Throwable): AiCallException {
        if (t is retrofit2.HttpException) {
            val body = runCatching { t.response()?.errorBody()?.string() }.getOrNull().orEmpty()
            val json = runCatching { org.json.JSONObject(body) }.getOrNull()
            val code = json?.optString("errorCode").orEmpty().ifBlank { null }
            val serverMsg = json?.optString("message").orEmpty()
            return AiCallException(serverMsg.ifBlank { SyncManager.friendlyError(t) }, code)
        }
        return AiCallException(SyncManager.friendlyError(t), (t as? AiCallException)?.errorCode)
    }

    /**
     * T-4：统一收口「计时 + 记 AiUsage + 失败翻译」。
     * 每个 AI 入口都必须走这里，否则「分端点/耗时/失败原因」就会漏记——这正是 v1.21 之前
     * 只有 total/fail 两个数的原因（每个函数各写一遍 runCatching，谁都不想再加字段）。
     */
    private suspend fun <T> tracked(
        context: Context,
        ep: String,
        block: suspend () -> T
    ): T {
        val t0 = SystemClock.elapsedRealtime()
        return try {
            block().also {
                AiUsage.record(context, ep, true, SystemClock.elapsedRealtime() - t0)
            }
        } catch (ce: CancellationException) {
            // 页面退出/协程取消不是 AI 失败，不能计入失败率
            throw ce
        } catch (e: Throwable) {
            val msg = (e as? AiCallException)?.message ?: e.message
            AiUsage.record(context, ep, false, SystemClock.elapsedRealtime() - t0, msg)
            throw failed(e)
        }
    }

    /** 一句话记账解析：「午饭 15 块」→ 账单字段；rules = 本机学到的分类规则摘要 */
    suspend fun parse(
        context: Context,
        rawText: String,
        persona: String? = null,
        rules: List<String>? = null
    ): AiParseData = withContext(Dispatchers.IO) {
        tracked(context, "parse") {
            // 日期基准跟着用户走：服务端容器是 UTC，它自己取 today 会与国内用户差 8 小时
            val today = java.time.LocalDate.now().toString()
            val resp = ApiFactory.ai(context)
                .parse(bearer(context), AiParseReq(rawText, persona, rules, today))
            if (resp.code != 0 || resp.data == null) {
                throw AiCallException(resp.message.ifEmpty { "" }, resp.errorCode)
            }
            resp.data
        }
    }

    /** 截图识别（多模态走服务器，端侧不再需要自己配 key）：压缩 JPEG → base64 → /api/ai/vision */
    suspend fun vision(context: Context, jpegBytes: ByteArray): AiResult =
        withContext(Dispatchers.IO) {
            tracked(context, "vision") {
                val b64 = java.util.Base64.getEncoder().encodeToString(jpegBytes)
                val resp = ApiFactory.ai(context).vision(bearer(context), AiVisionReq(b64))
                if (resp.code != 0 || resp.data == null) {
                    throw AiCallException(resp.message.ifEmpty { "" }, resp.errorCode)
                }
                val d = resp.data
                AiResult(d.amount, d.merchant, d.time, d.category)
            }
        }

    /** 洞察卡 / 月度报告文案（kind=monthly_report 走服务端专用画像提示词） */
    suspend fun insight(
        context: Context,
        kind: String,
        ruleHits: List<String>,
        stats: String,
        persona: String? = null
    ): String = withContext(Dispatchers.IO) {
        tracked(context, if (kind == "monthly_report") "monthly" else "insight") {
            val resp = ApiFactory.ai(context)
                .insight(bearer(context), AiInsightReq(kind, ruleHits, stats, persona))
            if (resp.code != 0 || resp.data == null) {
                throw AiCallException(resp.message.ifEmpty { "" }, resp.errorCode)
            }
            resp.data.text
        }
    }

    /**
     * 订阅识别（F7 真调 AI）：把近几个月账单摘要交给服务端做语义判断，
     * 只认「连续按月出现、金额稳定」的固定支出；失败由调用方降级到本地规则。
     */
    suspend fun subscribeScan(
        context: Context,
        txSummary: String,
        existing: List<String>
    ): List<SubscribeScanItem> = withContext(Dispatchers.IO) {
        tracked(context, "subscribe") {
            val resp = ApiFactory.ai(context)
                .subscribeScan(bearer(context), SubscribeScanReq(txSummary, existing))
            if (resp.code != 0 || resp.data == null) {
                throw AiCallException(resp.message.ifEmpty { "" }, resp.errorCode)
            }
            resp.data.items
        }
    }

    /**
     * 重复账单语义复核（档二①）：候选由本地规则（金额相同+日期接近+商户相似）先筛，
     * AI 只判「是不是同一笔被记了两次」，服务端还会扔掉 id 对不上的幻觉结论。
     * 返回的只是**建议**：调用方必须做建议式 UI 让用户确认，绝不自动合并（合并不可逆）。
     */
    suspend fun duplicateScan(
        context: Context,
        candidates: List<AiDupCand>
    ): List<AiDupVerdict> = withContext(Dispatchers.IO) {
        tracked(context, "duplicate") {
            val resp = ApiFactory.ai(context)
                .duplicateScan(bearer(context), AiDuplicateScanReq(candidates))
            if (resp.code != 0 || resp.data == null) {
                throw AiCallException(resp.message.ifEmpty { "" }, resp.errorCode)
            }
            resp.data.verdicts
        }
    }

    /**
     * 批量归类建议（档二②）：用 index 对齐而不用账单 id——一次性只送 ≤30 笔，
     * 服务端只回白名单分类，调用方按 index 写回自己那份账单列表。
     * rules = 本机已学规则摘要（与 parse 同格式），让 AI 优先遵循用户习惯。
     */
    /** v1.29 服务端读类工具审计：未登录时服务端返回空列表（不是错误） */
    suspend fun toolAudit(context: Context, limit: Int = 20): List<AiToolAuditRow> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resp = ApiFactory.ai(context).toolAudit(bearer(context), limit)
                if (resp.code != 0) emptyList() else resp.data ?: emptyList()
            }.getOrDefault(emptyList())
        }

    /**
     * v1.33 外部 MCP 工具健康度：服务端审计聚合（成功率 + 熔断状态）。
     * 未登录 / 没登记外部上游时服务端返回空列表，这里按"没有"处理，不报错（工具健康度不是主链路）。
     */
    suspend fun externalToolHealth(context: Context): AiToolHealthData? =
        withContext(Dispatchers.IO) {
            runCatching {
                val resp = ApiFactory.ai(context).toolHealth(bearer(context))
                if (resp.code != 0) null else resp.data
            }.getOrNull()
        }

    /** v1.33 恢复被熔断的外部工具：成功返回 true（失败不打扰主流程，调用方自己给提示） */
    suspend fun resetExternalTool(context: Context, name: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                ApiFactory.ai(context).resetTool(bearer(context), name).code == 0
            }.getOrDefault(false)
        }

    suspend fun classifyBatch(
        context: Context,
        items: List<AiClassifyItem>,
        rules: List<String> = emptyList()
    ): List<AiClassifyRec> = withContext(Dispatchers.IO) {
        tracked(context, "classify") {
            val resp = ApiFactory.ai(context)
                .classifyBatch(bearer(context), AiClassifyReq(items, rules))
            if (resp.code != 0 || resp.data == null) {
                throw AiCallException(resp.message.ifEmpty { "" }, resp.errorCode)
            }
            resp.data.recs
        }
    }

    /**
     * 语义化搜索查询计划（N4）：「上周公司楼下那顿」→ 查询条件。
     * AI 只出条件、客户端拿账本在本地过滤（零幻觉、账本数据不出端），
     * 服务端已把非法值全部降级成「不限」，所以这里拿到的条件可以直接用。
     */
    suspend fun searchPlan(
        context: Context,
        query: String,
        nowYear: Int,
        nowMonth: Int
    ): AiSearchPlan = withContext(Dispatchers.IO) {
        tracked(context, "search") {
            val resp = ApiFactory.ai(context)
                .searchPlan(bearer(context), AiSearchPlanReq(query, nowYear, nowMonth))
            if (resp.code != 0 || resp.data == null) {
                throw AiCallException(resp.message.ifEmpty { "" }, resp.errorCode)
            }
            resp.data.plan
        }
    }
}

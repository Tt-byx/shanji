package com.shanji.app.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 一次 AI 调用的留痕（T-4 可审计）。
 *
 * 只存在本机 SharedPreferences，不上传：这是"给用户看的账"，不是服务端监控。
 * [ms] 是端到端耗时（发出请求 → 拿到响应/失败），[err] 只留一句人话，不存请求体，
 * 避免把账单内容写进日志类数据。
 */
@Serializable
data class AiCallEntry(
    val at: Long = 0L,
    val ep: String = "",
    val ok: Boolean = true,
    val ms: Long = 0L,
    val err: String = ""
)

/** 分端点聚合（当月）：次数、失败、平均耗时、token 用量（v1.25 补） */
data class AiEndpointStat(
    val ep: String,
    val label: String,
    val total: Int,
    val fail: Int,
    val avgMs: Long,
    val promptTokens: Long = 0L,
    val completionTokens: Long = 0L
) {
    val tokens: Long get() = promptTokens + completionTokens
}

/**
 * AI 使用统计（端侧口径）：按月 + 分端点记录调用次数、失败次数、耗时与失败原因。
 *
 * v1.22（T-4）从「只有 total/fail 两个数」升级为三件事：
 * 1. 分端点：parse/vision/chat/insight/monthly/subscribe/duplicate/classify/search 各算各的；
 * 2. 耗时：每次调用记毫秒，页面能看到"平均 4.2 秒"而不是只有一个次数；
 * 3. 最近明细：环形缓冲保留最近 60 次（时间/端点/成败/耗时/失败原因），我的页可展开查看。
 *
 * 并发保护：record 是 read-modify-write，两个 AI 请求同时返回时不加锁会互相覆盖丢计数（G6）。
 */
object AiUsage {

    internal fun failureCategory(message: String?): String {
        val text = message.orEmpty()
        return when {
            listOf("网络", "超时", "timeout", "offline").any { text.contains(it, true) } -> "网络异常或超时"
            listOf("登录", "授权", "认证").any { it in text } -> "需要重新登录"
            listOf("繁忙", "稍后再试", "频繁").any { it in text } -> "服务繁忙"
            else -> "调用失败"
        }
    }

    private const val PREFS = "shanji_ai_usage"
    private const val KEY_ENTRIES = "entries"
    private const val MAX_ENTRIES = 60
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }

    /** 端点 key → 用户能看懂的名字。新增端点时必须在这里补一行，否则明细里显示原始 key。 */
    fun label(ep: String): String = when (ep) {
        "parse" -> "一句话记账"
        "vision" -> "截图识别"
        "chat" -> "AI 对话"
        "insight" -> "本月洞察"
        "monthly" -> "月度画像"
        "subscribe" -> "订阅识别"
        "duplicate" -> "重复复核"
        "classify" -> "批量归类"
        "search" -> "语义搜索"
        "other" -> "其它"
        else -> ep
    }

    private fun key(): String = java.time.YearMonth.now().toString()

    /**
     * v1.25 补：记一次调用的 token 用量（服务端通过 X-Ai-*-Tokens 头 / done 事件回传）。
     * 与 [record] 分开记，避免调用点为了 token 改一堆签名。
     */
    fun recordTokens(context: Context, ep: String, prompt: Long, completion: Long) {
        if (prompt <= 0 && completion <= 0) return
        synchronized(lock) {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val k = key()
            p.edit()
                .putLong("${k}_pt", p.getLong("${k}_pt", 0L) + prompt)
                .putLong("${k}_ct", p.getLong("${k}_ct", 0L) + completion)
                .putLong("${k}_${ep}_pt", p.getLong("${k}_${ep}_pt", 0L) + prompt)
                .putLong("${k}_${ep}_ct", p.getLong("${k}_${ep}_ct", 0L) + completion)
                .apply()
        }
    }

    /** 当月 token 合计（prompt, completion） */
    fun monthlyTokens(context: Context): Pair<Long, Long> = synchronized(lock) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val k = key()
        p.getLong("${k}_pt", 0L) to p.getLong("${k}_ct", 0L)
    }

    /** 粗略成本估算（元）：按 ¥2/百万输入 + ¥8/百万输出，仅给用户一个量级 */
    fun estimateCost(prompt: Long, completion: Long): Double =
        prompt / 1_000_000.0 * 2.0 + completion / 1_000_000.0 * 8.0

    /** Scrub free-form error fragments from pre-upgrade history on the first read or update. */
    private fun entries(p: android.content.SharedPreferences): List<AiCallEntry> {
        val previous = runCatching {
            json.decodeFromString<List<AiCallEntry>>(p.getString(KEY_ENTRIES, "[]") ?: "[]")
        }.getOrDefault(emptyList())
        val cleaned = previous.map { entry ->
            entry.copy(err = if (entry.ok) "" else failureCategory(entry.err))
        }
        if (cleaned != previous) p.edit().putString(KEY_ENTRIES, json.encodeToString(cleaned)).apply()
        return cleaned
    }

    /** 记一次调用结果。ep 用上面的端点 key；ms 为端到端耗时（毫秒）。 */
    fun record(
        context: Context,
        ep: String,
        ok: Boolean,
        ms: Long,
        err: String? = null
    ) = synchronized(lock) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val k = key()
        val e = p.edit()
        e.putInt("${k}_total", p.getInt("${k}_total", 0) + 1)
        e.putInt("${k}_fail", p.getInt("${k}_fail", 0) + (if (ok) 0 else 1))
        e.putInt("${k}_${ep}_total", p.getInt("${k}_${ep}_total", 0) + 1)
        if (!ok) e.putInt("${k}_${ep}_fail", p.getInt("${k}_${ep}_fail", 0) + 1)
        e.putLong("${k}_${ep}_ms", p.getLong("${k}_${ep}_ms", 0L) + ms.coerceAtLeast(0L))

        // 最近明细：保留跨月最近 60 条（按时间自然淘汰），月份只在统计聚合里区分
        val old = entries(p)
        val next = (old + AiCallEntry(
            at = System.currentTimeMillis(),
            ep = ep,
            ok = ok,
            ms = ms.coerceAtLeast(0L),
            // 原始异常或响应片段可能包含账单、会话、地址或令牌。只保留固定的故障类别。
            err = if (ok) "" else failureCategory(err)
        )).takeLast(MAX_ENTRIES)
        e.putString(KEY_ENTRIES, json.encodeToString(next))
        e.apply()
    }

    /** 兼容旧调用点：只记"其它"端点。新代码请用带 ep 的重载。 */
    fun record(context: Context, ok: Boolean) = record(context, "other", ok, 0L, null)

    /** 当前月（total, fail） */
    fun current(context: Context): Pair<Int, Int> = synchronized(lock) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val k = key()
        p.getInt("${k}_total", 0) to p.getInt("${k}_fail", 0)
    }

    /**
     * 当月分端点聚合：只返回真正调用过的端点（total>0），按次数降序。
     * 一个都没调过时返回空列表，UI 显示"本月还没有 AI 调用"。
     */
    fun endpoints(context: Context): List<AiEndpointStat> = synchronized(lock) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val k = key()
        listOf("chat", "parse", "vision", "insight", "monthly", "classify", "search", "duplicate", "subscribe", "other")
            .mapNotNull { ep ->
                val total = p.getInt("${k}_${ep}_total", 0)
                if (total <= 0) return@mapNotNull null
                AiEndpointStat(
                    ep = ep,
                    label = label(ep),
                    total = total,
                    fail = p.getInt("${k}_${ep}_fail", 0),
                    avgMs = p.getLong("${k}_${ep}_ms", 0L) / total,
                    promptTokens = p.getLong("${k}_${ep}_pt", 0L),
                    completionTokens = p.getLong("${k}_${ep}_ct", 0L)
                )
            }
            .sortedByDescending { it.total }
    }

    /** 最近 N 次调用（跨月，按时间倒序）。 */
    fun recent(context: Context, limit: Int = 20): List<AiCallEntry> = synchronized(lock) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = entries(p)
        all.takeLast(limit.coerceIn(1, MAX_ENTRIES)).reversed()
    }

    /** 清空全部统计与明细（「清空 AI 学习记录」之外的独立入口，调试/隐私用）。 */
    fun clear(context: Context) = synchronized(lock) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

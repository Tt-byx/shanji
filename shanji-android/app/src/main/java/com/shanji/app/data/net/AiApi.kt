package com.shanji.app.data.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

/* ---- AI 中转接口（服务器持有 GLM key） DTO ---- */

/**
 * AI 接口专用响应包装：比通用 ApiResponse 多一个 errorCode（A-09）。
 * 服务端限流类错误（429）会带 errorCode="AI_BUSY"，客户端据此结构化判定「AI 忙」，
 * 不用再去 message 里找「频繁」「忙不过来」这种文案（文案一改就失效，v1.20 前就是这么坏的）。
 * 服务端不返回该字段时为 null，与通用 ApiResponse 完全兼容。
 */
@Serializable
data class AiResponse<T>(
    val code: Int,
    val message: String = "",
    val data: T? = null,
    val errorCode: String? = null
)

/** 服务端限流错误的 errorCode 取值（服务端见 AiController.ERROR_AI_BUSY，两端同口径） */
const val AI_ERROR_BUSY = "AI_BUSY"

@Serializable
data class AiParseReq(
    val rawText: String,
    val persona: String? = null,
    /** 用户本机学到的分类规则摘要（商户+金额+时段 → 分类），让 AI 越用越准 */
    val rules: List<String>? = null,
    /**
     * 客户端本地的「今天」（yyyy-MM-dd）。服务端容器是 UTC，自己取 today 在跨零点
     * 8 小时窗口里会和用户不是同一天，所以日期基准必须由客户端给。
     */
    val today: String? = null
)

@Serializable
data class AiParseData(
    val amount: Double = 0.0,
    val type: String = "expense",
    val merchant: String = "",
    val category: String = "other",
    val note: String = "",
    /** AI 解析出的日期 yyyy-MM-dd；空串 = 这句话没提日期（不是 null，不要拿今天去猜） */
    val date: String = "",
    /** AI 解析出的时刻 HH:mm；空串 = 这句话没提时间点 */
    val time: String = ""
)

@Serializable
data class AiChatMsg(val role: String, val content: String)

@Serializable
data class AiChatReq(
    val messages: List<AiChatMsg>,
    val context: String? = null,
    val persona: String? = null,
    /**
     * 工具 schema（OpenAI 兼容）：客户端声明"我会执行这些工具"，服务端据此走 function calling。
     * 空 = 老路（#ACT# 文本协议，v1.24 之前的行为，全量保留）。
     */
    val tools: List<JsonElement>? = null
)

@Serializable
data class AiAction(
    val fn: String = "",
    // 服务端 params 值可能是数字/字符串，用 JsonElement 兜住
    val params: Map<String, JsonElement> = emptyMap(),
    /** v1.25：模型给的 tool_call id（call_xxx），用于审计；老 #ACT# 路径为空 */
    val id: String = ""
)

@Serializable
data class AiChatData(
    val reply: String = "",
    val actions: List<AiAction> = emptyList()
)

@Serializable
data class AiInsightReq(
    val kind: String,
    val ruleHits: List<String> = emptyList(),
    val stats: String? = null,
    val persona: String? = null
)

@Serializable
data class AiInsightData(val text: String = "")

@Serializable
data class AiVisionReq(val image: String) // base64 JPEG（不带 data: 前缀）

@Serializable
data class AiVisionData(
    val amount: Double? = null,
    val merchant: String? = null,
    val time: String? = null,   // "yyyy-MM-dd HH:mm"，识别不出为 null
    val category: String? = null,
    val product: Boolean = false,
    val productName: String? = null,
    val productPrice: Double? = null
)

/* ---- AI 订阅识别（F7：真调 AI 语义判断，本地规则只作兜底） ---- */

@Serializable
data class SubscribeScanReq(
    /** 近 N 个月账单摘要，每行：yyyy-MM-dd|商户|金额|分类key|账户id（服务端不存，只做本次判断） */
    val txSummary: String,
    /** 已有订阅/规则的商户名，识别结果里跳过 */
    val existing: List<String> = emptyList()
)

@Serializable
data class SubscribeScanItem(
    val name: String = "",
    val amount: Double = 0.0,
    val category: String = "other",
    val cycle: String = "monthly",   // monthly | yearly
    val dayOfMonth: Int = 1,
    val dueMonth: Int = 0,           // yearly 1~12
    val accountId: String = ""       // 服务端从账单摘要回填的账户 id
)

@Serializable
data class SubscribeScanData(val items: List<SubscribeScanItem> = emptyList())

/* ---- 档二①：重复账单语义复核（本地规则先筛候选，AI 只判是不是同一笔被记了两次） ---- */

@Serializable
data class AiDupCand(
    val id: String,
    val merchant: String = "",
    val amount: Double = 0.0,
    /** 账单时间的展示文本（"2026-03-01 12:30" / "2026-03-01" 都行），AI 只拿来看先后 */
    val tsText: String = "",
    val category: String = "other"
)

/**
 * v1.33：服务端「外部 MCP 工具健康度」一行。
 *
 * 外部工具由服务端自动执行，用户没有「采纳 / 拒绝」这一拍，
 * 所以这里用**成功率**（ok / calls）代替采纳率：成功率长期过低就熔断（模型看不到该工具）。
 */
@Serializable
data class AiExternalToolHealth(
    val name: String = "",
    val calls: Int = 0,
    val ok: Int = 0,
    val error: Int = 0,
    val rate: Int = 100,
    val tripped: Boolean = false,
    val resetAt: Long = 0,
    val lastAt: Long = 0,
    // v1.34 熔断自动恢复：连续熔断次数、预计自动重试时刻、本次拉取是否刚发生自动恢复
    val tripCount: Int = 0,
    val trippedAt: Long = 0,
    val autoRestoreAt: Long = 0,
    val autoRestored: Boolean = false,
    val tripReason: String = ""
)

@Serializable
data class AiToolHealthData(
    val windowDays: Int = 30,
    val minCalls: Int = 5,
    val minRate: Int = 60,
    val tools: List<AiExternalToolHealth> = emptyList()
)

@Serializable
data class AiToolResetData(val reset: Boolean = false, val name: String = "")

/** v1.29 服务端读类工具审计的一行（服务端直跑的 query_tx/trend 等） */
@Serializable
data class AiToolAuditRow(
    val id: Long = 0,
    val tool: String = "",
    val args: String = "",
    val resultLen: Int = 0,
    val at: Long = 0
)

@Serializable
data class AiDuplicateScanReq(val candidates: List<AiDupCand>)

/**
 * 复核结论。isDuplicate 只是 AI 的**建议**（服务端也不判决）：
 * 重复合并是破坏性操作，UI 必须做建议式展示，让用户自己点确认，禁止自动合并。
 */
@Serializable
data class AiDupVerdict(
    val ids: List<String> = emptyList(),
    /** 属性名 isDuplicate 即 JSON 字段名（服务端 record 组件同名，已实测两端一致） */
    val isDuplicate: Boolean = false,
    val reason: String = "",
    val suggestion: String = ""
)

@Serializable
data class AiDuplicateScanData(val verdicts: List<AiDupVerdict> = emptyList())

/* ---- 档二②：批量归类建议（index 对齐，不用 id） ---- */

@Serializable
data class AiClassifyItem(
    /** 客户端给的序号，服务端原样回传，用来对齐「这是哪一笔」 */
    val index: Int,
    val merchant: String = "",
    val amount: Double = 0.0,
    val accountId: String = ""
)

@Serializable
data class AiClassifyReq(
    val items: List<AiClassifyItem>,
    /** 本机已学规则摘要（与 /parse 的 rules 同格式），让 AI 优先遵循用户习惯 */
    val rules: List<String> = emptyList()
)

@Serializable
data class AiClassifyRec(val index: Int = -1, val category: String = "other")

@Serializable
data class AiClassifyData(val recs: List<AiClassifyRec> = emptyList())

/* ---- N4：语义化搜索查询计划（AI 只出条件，客户端本地过滤 → 零幻觉） ---- */

@Serializable
data class AiSearchPlanReq(val query: String, val nowYear: Int, val nowMonth: Int)

/** 查询条件：空串 / 0 表示不限；服务端已规范化，可直接拿去本地过滤 */
@Serializable
data class AiSearchPlan(
    val keyword: String = "",
    val category: String = "",
    val minAmount: Double = 0.0,
    val maxAmount: Double = 0.0,
    val fromDate: String = "",   // yyyy-MM-dd
    val toDate: String = "",     // yyyy-MM-dd
    val type: String = ""        // expense | income | transfer | adjust | 空
)

@Serializable
data class AiSearchPlanData(val plan: AiSearchPlan = AiSearchPlan())

/* ---- AI 结构化卡片（#ACT# JSON 的 card 字段，随正文 #CARD# 行持久化） ---- */

@Serializable
data class AiCardBtn(
    val label: String = "",
    val fn: String = "",        // queryTx | budget_set | addTx
    val params: Map<String, JsonElement> = emptyMap()
)

@Serializable
data class AiCard(
    val title: String = "",
    val lines: List<String> = emptyList(),
    val buttons: List<AiCardBtn> = emptyList()
)

interface AiApi {
    // AI 接口服务端已放开匿名访问：有 token 就带（Retrofit 对 null 不发该头），没有也能用
    @POST("api/ai/parse")
    suspend fun parse(
        @Header("Authorization") bearer: String?,
        @Body req: AiParseReq
    ): AiResponse<AiParseData>

    /** 截图识别（多模态）：端上只传压缩后的 base64，key 在服务端 */
    @POST("api/ai/vision")
    suspend fun vision(
        @Header("Authorization") bearer: String?,
        @Body req: AiVisionReq
    ): AiResponse<AiVisionData>

    /** 启动后台生成任务，立即返回 messageId（生成在服务端执行，不依赖客户端连接） */
    @POST("api/ai/chat/task")
    suspend fun startTask(
        @Header("Authorization") bearer: String?,
        @Body req: AiChatReq
    ): ApiResponse<String>

    /**
     * SSE 断点续传读取：offset = 已收到的正文字符数，服务端只补发缺失部分；
     * 任务已完成则补发完整内容后发 done 关闭。
     * @Streaming 必须有：否则 Retrofit 把整个响应缓冲进内存，流式即失效。
     */
    @Streaming
    @GET("api/ai/chat/stream/{id}")
    suspend fun streamTask(
        @Header("Authorization") bearer: String?,
        @Path("id") id: String,
        @Query("offset") offset: Long
    ): okhttp3.ResponseBody

    @POST("api/ai/insight")
    suspend fun insight(
        @Header("Authorization") bearer: String?,
        @Body req: AiInsightReq
    ): AiResponse<AiInsightData>

    /** 订阅识别：客户端把账单摘要交给服务端 AI 判断（F7），失败由客户端本地规则兜底 */
    @POST("api/ai/subscribe-scan")
    suspend fun subscribeScan(
        @Header("Authorization") bearer: String?,
        @Body req: SubscribeScanReq
    ): AiResponse<SubscribeScanData>

    /** 重复账单语义复核（档二①）：返回的只是建议，调用方必须让用户确认，禁止自动合并 */
    @POST("api/ai/duplicate-scan")
    suspend fun duplicateScan(
        @Header("Authorization") bearer: String?,
        @Body req: AiDuplicateScanReq
    ): AiResponse<AiDuplicateScanData>

    /** 批量归类建议（档二②）：index 对齐，服务端只回白名单内的分类，调用方本地写回 */
    @POST("api/ai/classify-batch")
    suspend fun classifyBatch(
        @Header("Authorization") bearer: String?,
        @Body req: AiClassifyReq
    ): AiResponse<AiClassifyData>

    /** v1.29 读类工具审计：服务端替用户直接跑过的工具调用（可追溯的另一半） */
    @GET("api/ai/tool-audit")
    suspend fun toolAudit(
        @Header("Authorization") bearer: String?,
        @Query("limit") limit: Int = 20
    ): AiResponse<List<AiToolAuditRow>>

    /**
     * v1.33 外部 MCP 工具健康度：服务端审计按工具聚合（成功率 + 熔断状态）。
     * 没登录就返回空列表（不是错误）。
     */
    @GET("api/ai/tool-health")
    suspend fun toolHealth(
        @Header("Authorization") bearer: String?
    ): AiResponse<AiToolHealthData>

    /** v1.33 恢复被熔断的外部工具（清掉熔断标记，从当前时间重新统计） */
    @POST("api/ai/tool-health/{name}/reset")
    suspend fun resetTool(
        @Header("Authorization") bearer: String?,
        @Path("name") name: String
    ): AiResponse<AiToolResetData>

    /** 语义化搜索查询计划（N4）：只拿查询条件，过滤在本地做 */
    @POST("api/ai/search-plan")
    suspend fun searchPlan(
        @Header("Authorization") bearer: String?,
        @Body req: AiSearchPlanReq
    ): AiResponse<AiSearchPlanData>
}

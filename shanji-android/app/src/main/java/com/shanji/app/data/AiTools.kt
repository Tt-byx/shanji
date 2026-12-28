package com.shanji.app.data

import com.shanji.app.data.net.AiAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * v1.25 Agent 内核（地基 A）：工具 schema 与 tool_calls 解析。
 *
 * 协议变化：v1.24 之前模型在正文首行手写 `#ACT#{...}`，参数没有 schema 约束
 * （v1.17 实测的「商户 A 的 name + 商户 B 的 dayOfMonth」就是参数错位来的）。
 * 现在客户端把工具 schema 放进请求的 tools，服务端走 OpenAI 兼容 function calling，
 * 模型回 tool_calls；参数由 schema 约束，工具集合可枚举。
 *
 * 兼容：服务端两条协议都保留（`#ACT#` 给老 APK），本地也继续认 `actions` 形态，
 * 所以这里把两种形态统一成同一份 `List<AiAction>`，执行逻辑完全复用，不分叉。
 */
object AiTools {

    /** 工具名 → 客户端内部动作名（与 #ACT# 的 fn 对齐，handleAct 不用改） */
    private val NAME_TO_FN = mapOf(
        "query_tx" to "queryTx",
        "query_meal" to "queryTx",
        "trend" to "trend",
        "add_tx" to "addTx",
        "set_budget" to "budget_set",
        "update_tx" to "tx_update",
        "delete_tx" to "tx_delete",
        "subscribe_scan" to "subscribe"
    )

    /**
     * 内部动作名 → 协议工具名。
     *
     * 审计落库统一用**协议名**：ToolHealth 的 WRITE_TOOLS、待办页的采纳分支都按
     * snake_case 写死比对，而执行链路用的是内部名（addTx/tx_update/budget_set）——
     * 原来两边对不上，「采纳率自动关工具」永远没有样本、待办页点采纳等于什么都没做。
     * 已经是协议名的原样返回（幂等）。
     */
    fun wireName(fn: String): String =
        NAME_TO_FN.entries.firstOrNull { it.value == fn }?.key ?: fn

    private const val CATS = """["dining","transport","shopping","daily","entertainment","health","education","other"]"""

    /**
     * 工具定义（OpenAI 兼容，7 个，与客户端已实现的 7 个动作一一对应）。
     *
     * 只声明**真的能执行**的工具：声明了却执行不了，模型会反复重试并丢掉参数，
     * 比不声明更糟。后续加新能力时，schema 与 handleAct 的分支要同增。
     */
    private val SCHEMA_RAW = listOf(
        """{"type":"function","function":{"name":"query_tx","description":"按关键词/分类/月份查账单，返回笔数与合计金额","parameters":{"type":"object","properties":{"keyword":{"type":"string","description":"商户或备注里的关键词"},"category":{"type":"string","enum":$CATS,"description":"分类 key"},"month":{"type":"string","description":"月份，格式 yyyy-MM"}},"required":[]}}}""",
        """{"type":"function","function":{"name":"trend","description":"近 N 个月收支趋势（可选只看某个分类）","parameters":{"type":"object","properties":{"months":{"type":"integer","description":"回看月数，默认 6"},"category":{"type":"string","enum":$CATS,"description":"只看这个分类的支出"}},"required":[]}}}""",
        """{"type":"function","function":{"name":"add_tx","description":"记一笔账。客户端只填好表单等用户保存，不会直接写库","parameters":{"type":"object","properties":{"amount":{"type":"number","description":"金额，必须大于 0"},"merchant":{"type":"string","description":"商户名"},"category":{"type":"string","enum":$CATS,"description":"分类 key"},"type":{"type":"string","enum":["expense","income"],"description":"支出或收入"}},"required":["amount"]}}}""",
        """{"type":"function","function":{"name":"set_budget","description":"设置预算（总额或某个分类）","parameters":{"type":"object","properties":{"scope":{"type":"string","enum":["total","category"],"description":"total=总预算，category=分类预算"},"category":{"type":"string","enum":$CATS,"description":"scope=category 时必填"},"amount":{"type":"number","description":"预算金额"}},"required":["scope","amount"]}}}""",
        """{"type":"function","function":{"name":"update_tx","description":"改某笔账单的分类/金额/商户。只在能唯一确定 id 时调用，客户端会先弹确认","parameters":{"type":"object","properties":{"id":{"type":"string","description":"账单 id，只能用上下文里出现过的"},"category":{"type":"string","enum":$CATS,"description":"新分类 key"},"amount":{"type":"number","description":"新金额"},"merchant":{"type":"string","description":"新商户名"}},"required":["id"]}}}""",
        """{"type":"function","function":{"name":"delete_tx","description":"删某笔账单。只在能唯一确定 id 时调用，客户端会先弹确认并支持撤销","parameters":{"type":"object","properties":{"id":{"type":"string","description":"账单 id，只能用上下文里出现过的"}},"required":["id"]}}}""",
        """{"type":"function","function":{"name":"subscribe_scan","description":"识别并加入固定支出/订阅（会直接入库，用户可撤销）","parameters":{"type":"object","properties":{}}}}"""
    )

    /** 懒解析一次（名字 + schema），避免每个请求重复 parse */
    private val schemaPairs: List<Pair<String, JsonElement>> by lazy {
        SCHEMA_RAW.map { raw ->
            val el = Json.parseToJsonElement(raw)
            val fn = ((el as JsonObject)["function"] as JsonObject)["name"] as JsonPrimitive
            fn.content to el
        }
    }

    /** 是否走工具模式；改 false 即整体回退到 #ACT# 文本协议（服务端两条都支持） */
    private val TOOL_MODE = true

    /**
     * 请求要带的 tools；返回 null = 走老 #ACT# 协议。
     *
     * v1.32 P2：按 [disabled] 过滤——采纳率低的工具不再发给模型（真关，不是只做 UI 标注）。
     * disabled 为空时行为与旧版完全一致。
     */
    // Meal queries need the local, time-aware matcher. The server can only pre-run literal query_tx.
    fun requestTools(disabled: Set<String> = emptySet(), meals: Boolean = false): List<JsonElement>? =
        if (TOOL_MODE) schemaPairs.filter { it.first !in disabled }.map { (name, schema) ->
            if (meals && name == "query_tx") Json.parseToJsonElement(schema.toString()
                .replace("query_tx", "query_meal")
                .replace("商户或备注里的关键词", "按餐次查询时填早饭、午饭、晚饭或夜宵，也可填商户关键词"))
            else schema
        } else null

    /**
     * 解析服务端 act 事件。两种形态统一成同一份动作列表：
     * - tools 模式：`{"toolCalls":[{"id":"..","name":"query_tx","arguments":{...}}]}`
     * - 老 #ACT#：`{"actions":[{"fn":"queryTx","params":{...}}]}`
     * 认不出的工具名直接丢弃（服务端 schema 与客户端版本不一致时宁可不执行）。
     */
    fun parseAct(actJson: String): List<AiAction> {
        val el = runCatching { Json.parseToJsonElement(actJson) }.getOrNull() as? JsonObject
            ?: return emptyList()
        (el["toolCalls"] as? JsonArray)?.let { calls ->
            return calls.mapNotNull { c ->
                val o = c as? JsonObject ?: return@mapNotNull null
                val name = (o["name"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                val fn = NAME_TO_FN[name] ?: return@mapNotNull null
                val id = (o["id"] as? JsonPrimitive)?.content ?: ""
                AiAction(fn, o["arguments"] as? JsonObject ?: JsonObject(emptyMap()), id)
            }
        }
        val actions = el["actions"] as? JsonArray ?: return emptyList()
        return actions.mapNotNull { a ->
            val o = a as? JsonObject ?: return@mapNotNull null
            val fn = (o["fn"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            AiAction(fn, o["params"] as? JsonObject ?: JsonObject(emptyMap()))
        }
    }

    /** 参数 → JSON 文本，供审计日志落库（只求可读可查，不做严格序列化） */
    fun rawJson(params: Map<String, JsonElement>): String =
        params.entries.joinToString(prefix = "{", postfix = "}") { "\"${it.key}\":${it.value}" }
}
package com.shanji.server.ai;

import java.util.List;
import java.util.Map;

/** AI 接口请求/响应 DTO */
public class AiDtos {

    /**
     * 自然语言记账解析。rules = 客户端本机学到的分类规则摘要（商户+金额+时段 → 分类）
     *
     * <p>today：客户端本地的「今天」（yyyy-MM-dd）。为什么由客户端传而不由服务端取
     * LocalDate.now()——服务端容器是 UTC，客户端在国内 +8，跨零点前后 8 小时窗口里
     * 两边「今天」不是同一天，"昨晚 23:40 吃饭" 会被算成另一天。日期基准必须跟着用户走。
     * 老客户端不传时为 null，服务端退回自己的日期（仅作兜底，不参与计算）。
     */
    public record ParseRequest(String rawText, String persona, List<String> rules, String today) {}

    public record ParseResult(
        double amount,
        String type,        // expense | income
        String merchant,
        String category,    // 分类 key，如 food/transport
        String note,
        /**
         * 解析出的日期 yyyy-MM-dd；这句话没提日期就是空串（不是 null）。
         * 空串的语义是"没说"，客户端必须保留它原来的日期，不能用今天去猜。
         */
        String date,
        /**
         * 解析出的时刻 HH:mm；这句话没提时间点就是空串。
         * 只给时间不给日期时 date 为空串，语义是"今天那个时刻"。
         */
        String time
    ) {}

    /**
     * 对话（查账/记账），多轮由客户端维护。
     *
     * <p>tools 为 null/空 = 老客户端走 {@code #ACT#} 文本协议（v1.25 之前的行为，全量保留）；
     * 非空 = 新客户端声明「我会执行这些工具」，服务端改走 OpenAI 兼容 function calling，
     * 模型回 tool_calls 而不是在正文里手写 JSON。schema 由客户端给（工具的执行方在客户端）。
     */
    public record ChatRequest(List<Message> messages, String context, String persona, List<Tool> tools) {
        /** 兼容旧客户端/旧 APK：不带 tools */
        public ChatRequest(List<Message> messages, String context, String persona) {
            this(messages, context, persona, null);
        }
    }

    public record Message(String role, String content) {}

    /**
     * 工具 schema（OpenAI 兼容）：{@code {"type":"function","function":{...}}}。
     * function 里是 name/description/parameters(JSON Schema)，服务端原样透传给模型。
     */
    public record Tool(String type, Map<String, Object> function) {}

    /**
     * 模型发起的工具调用：id 用于回灌 tool 结果（OpenAI 协议要求一一对应），
     * arguments 已由服务端把 JSON 字符串解析成 Map（模型也可能给非法 JSON → 空 Map + raw 保留）。
     */
    public record ToolCall(String id, String name, Map<String, Object> arguments) {}

    public record ChatResult(String reply, List<Action> actions, List<ToolCall> toolCalls) {
        public ChatResult(String reply, List<Action> actions) {
            this(reply, actions, List.of());
        }
    }

    /**
     * 客户端执行的动作：
     * queryTx  查询账单（客户端查 Room 后把结果放进 messages 再发第二轮）
     * addTx    预填记账弹层（客户端打开 RecordSheet，不直接写库）
     */
    public record Action(String fn, Map<String, Object> params) {}

    /** 洞察卡 / 月度报告文案生成 */
    public record InsightRequest(String kind, List<String> ruleHits, String stats, String persona) {}

    public record InsightResult(String text) {}

    /** 截图识别（多模态）：客户端压缩上传，服务端持 key 调视觉模型 */
    public record VisionRequest(String image) {}

    // Keep quote fields separate. Clients predating product analysis should never see a quote as money paid.
    public record VisionResult(Double amount, String merchant, String time, String category,
                               boolean product, String productName, Double productPrice) {}

    /**
     * 订阅识别（F7 真调 AI）：客户端送近几个月账单摘要
     * （每行 yyyy-MM-dd|商户|金额|分类key|账户id），服务端 AI 做语义判断，
     * 服务端再做连续性校验（月付需连续 ≥3 月），只认真出现过的固定支出。
     */
    public record SubscribeScanRequest(String txSummary, List<String> existing) {}

    public record SubscribeScanItem(
        String name,
        double amount,
        String category,
        String cycle,      // monthly | yearly
        int dayOfMonth,
        int dueMonth,      // yearly 1~12，monthly 为 0
        String accountId   // 从账单摘要回填的账户 id（识别不出为空）
    ) {}

    public record SubscribeScanResult(List<SubscribeScanItem> items) {}

    /* ---------------- v1.21 新增：重复复核 / 批量归类 / 语义化搜索 ---------------- */

    /**
     * 重复账单语义复核（档二①）：客户端已经用本地规则（金额相同 + 日期接近 + 商户相似）
     * 筛出候选，服务端只让 AI 做语义判断「是不是同一笔消费被记了两次」。
     * 候选是一笔一行平铺，同一组候选由 AI 自己配对（客户端不再传组 id：组边界属于判重结论本身）。
     */
    public record DuplicateScanRequest(List<Cand> candidates) {}

    /** 候选账单：id 由客户端生成，服务端用它做「AI 不许编 id」的存在性校验 */
    public record Cand(String id, String merchant, double amount, String tsText, String category) {}

    public record DuplicateScanResult(List<Ver> verdicts) {}

    /**
     * 复核结论。注意 isDuplicate 只是 AI 的**建议**，服务端不判决、不合并：
     * 重复合并是破坏性操作，客户端必须做建议式 UI，让用户自己确认。
     * JSON 字段名就是 isDuplicate（Jackson 对 record 用组件名原样序列化，已验证）。
     */
    public record Ver(
        List<String> ids,       // 至少 2 个，且全部来自请求
        boolean isDuplicate,
        String reason,          // ≤20 字中文
        String suggestion       // ≤20 字中文（怎么处理，不替用户下结论）
    ) {}

    /**
     * 批量归类建议（档二②）：用 index 对齐而不用 id——
     * 走对话批处理会把上下文顶爆，且账单 id 只在客户端侧可靠，服务端不该持有业务 id。
     * rules 是客户端本机已学规则的文本摘要（与 /parse 的 rules 同格式）。
     */
    public record ClassifyBatchRequest(List<Item> items, List<String> rules) {}

    /** 待归类的一笔：index 是客户端给的序号，原样回传即表示「这一笔」 */
    public record Item(int index, String merchant, double amount, String accountId) {}

    public record ClassifyBatchResult(List<Rec> recs) {}

    /** 归类建议：index 必须回落在请求里且不重复，category 必须过白名单 */
    public record Rec(int index, String category) {}

    /**
     * 语义化搜索查询计划（N4）：AI 只把自然语言翻译成查询条件，
     * 真正的过滤在客户端本地做（数据不出端 + 零幻觉）。
     */
    public record SearchPlanRequest(String query, int nowYear, int nowMonth) {}

    public record SearchPlanResult(Plan plan) {}

    /**
     * 查询条件：空串 / 0 表示「不限」。服务端已规范化，不会出现 null、非法 key 或非法日期。
     * minAmount/maxAmount 为 0 时按不限处理（账单金额恒 > 0，0 作为下限没有实际过滤意义）。
     */
    public record Plan(
        String keyword,
        String category,    // 8 个支出分类 key 之一，或空串
        Double minAmount,
        Double maxAmount,
        String fromDate,    // yyyy-MM-dd
        String toDate,      // yyyy-MM-dd
        String type         // expense | income | transfer | adjust | 空串
    ) {}
}

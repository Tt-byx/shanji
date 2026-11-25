package com.shanji.server.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanji.server.common.BizException;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

/**
 * GLM 文本模型中转（服务器持有 apiKey，客户端不配 key）。
 * 内存敏感：连接超时 15s、max_tokens 限 800、信号量 2 并发。
 */
@Slf4j
@Service
public class AiService {

    private static final ObjectMapper M = new ObjectMapper();
    private static final Semaphore LIMIT = new Semaphore(2);

    @Value("${shanji.ai.apiKey:${GLM_API_KEY:}}")
    private String apiKey;

    @Value("${shanji.ai.baseUrl:https://open.bigmodel.cn/api/paas/v4}")
    private String baseUrl;

    @Value("${shanji.ai.model:glm-4-flash}")
    private String model;

    private RestClient client;

    @PostConstruct
    void init() {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(15_000);
        f.setReadTimeout(60_000);
        this.client = RestClient.builder()
            .baseUrl(baseUrl)
            .requestFactory(f)
            .build();
    }

    private void ensureConfigured() {
        if (apiKey == null || apiKey.isBlank()) {
            throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 还没配置好，先手动记账");
        }
    }

    /** 调 chat/completions，返回 content 原文；GLM 异常统一翻成人话 */
    private String chat(String system, String user, double temperature) {
        ensureConfigured();
        if (!LIMIT.tryAcquire()) {
            throw new BizException(HttpStatus.TOO_MANY_REQUESTS, "AI 忙不过来，稍后再试");
        }
        try {
            Map<String, Object> body = Map.of(
                "model", model,
                "temperature", temperature,
                // 推理模型的 reasoning 也计费计长，留足正文空间
                "max_tokens", 2000,
                "messages", List.of(
                    Map.of("role", "system", "content", system),
                    Map.of("role", "user", "content", user)
                )
            );
            String resp = client.post()
                .uri("/chat/completions")
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .body(body)
                .retrieve()
                .body(String.class);
            JsonNode root = M.readTree(resp);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (content.isMissingNode() || content.asText().isBlank()) {
                throw new BizException(HttpStatus.BAD_GATEWAY, "AI 没回话，稍后再试");
            }
            return content.asText().trim();
        } catch (BizException e) {
            throw e;
        } catch (org.springframework.web.client.RestClientResponseException e) {
            int sc = e.getStatusCode().value();
            if (sc == 401) throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 密钥不对，联系管理员");
            if (sc == 429) throw new BizException(HttpStatus.TOO_MANY_REQUESTS, "AI 用得太频繁了，歇一会儿");
            log.warn("GLM http error: {} {}", sc, e.getResponseBodyAsString());
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 服务开了小差，稍后再试");
        } catch (Exception e) {
            log.warn("GLM call failed: {}", e.toString());
            throw new BizException(HttpStatus.BAD_GATEWAY, "连不上 AI 服务，稍后再试");
        } finally {
            LIMIT.release();
        }
    }

    /** 从模型回复里抠出 JSON（容忍 ```json 围栏和前后废话） */
    private JsonNode extractJson(String text) {
        String t = text.trim();
        int s = t.indexOf('{');
        int e = t.lastIndexOf('}');
        if (s < 0 || e <= s) return null;
        try {
            return M.readTree(t.substring(s, e + 1));
        } catch (Exception ex) {
            return null;
        }
    }

    /** 抠 JSON 数组（订阅识别这类只回数组的场景） */
    private JsonNode extractJsonArray(String text) {
        String t = text.trim();
        int s = t.indexOf('[');
        int e = t.lastIndexOf(']');
        if (s < 0 || e <= s) return null;
        try {
            return M.readTree(t.substring(s, e + 1));
        } catch (Exception ex) {
            return null;
        }
    }

    private static final String VISION_SYSTEM = """
        你是支付账单识别助手。从付款截图中提取信息，只返回一个 JSON 对象，格式：
        {"amount": 数字(支出金额，正数), "merchant": "商户或事项名称", "category": "分类key", "time": "yyyy-MM-dd HH:mm"(付款时间,未知则为 null)}
        category 必须从下面 8 个 key 里选，按语义判断，不要输出 other，除非确实无法归类：
        dining=吃饭/外卖/奶茶/咖啡/食堂 transport=打车/地铁/公交/高铁/加油
        shopping=买衣服/数码/网购/淘宝/京东 daily=日用品/纸巾/理发/话费
        entertainment=电影/游戏/会员/演出 health=看病/药品/体检
        education=书/课程/学费/文具 other=实在无法归类
        不要返回任何其他文字、解释或 markdown 代码块标记。
        """;

    /** 截图识别：多模态 content（文本 + base64 图片），deepseek-flash 支持图片输入 */
    public AiDtos.VisionResult vision(AiDtos.VisionRequest req) {
        String img = req.image() == null ? "" : req.image().trim();
        if (img.isEmpty()) {
            throw new BizException(HttpStatus.BAD_REQUEST, "没有收到图片");
        }
        if (img.length() > 2_000_000) { // ~1.5MB jpg 的 base64，超限拒收防打爆内存
            throw new BizException(HttpStatus.BAD_REQUEST, "图片太大，请截小一点");
        }
        ensureConfigured();
        if (!LIMIT.tryAcquire()) {
            throw new BizException(HttpStatus.TOO_MANY_REQUESTS, "AI 忙不过来，稍后再试");
        }
        try {
            Map<String, Object> body = Map.of(
                "model", model,
                "temperature", 0.1,
                // 推理模型的 reasoning 也计费计长：300 会被 reasoning 吃光导致 content 为空
                "max_tokens", 1000,
                "messages", List.of(
                    Map.of("role", "system", "content", VISION_SYSTEM),
                    Map.of("role", "user", "content", List.of(
                        Map.of("type", "text", "text", "识别这张付款截图的金额、商户和付款时间"),
                        Map.of("type", "image_url", "image_url",
                            Map.of("url", "data:image/jpeg;base64," + img))
                    ))
                )
            );
            String resp = client.post()
                .uri("/chat/completions")
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .body(body)
                .retrieve()
                .body(String.class);
            JsonNode content = M.readTree(resp).path("choices").path(0).path("message").path("content");
            if (content.isMissingNode() || content.asText().isBlank()) {
                throw new BizException(HttpStatus.BAD_GATEWAY, "AI 没回话，稍后再试");
            }
            JsonNode j = extractJson(content.asText());
            if (j == null || !j.path("amount").isNumber()) {
                throw new BizException(HttpStatus.BAD_GATEWAY, "没认出金额，请手动填写");
            }
            double amount = j.path("amount").asDouble();
            if (amount <= 0 || amount > 1_000_000) {
                throw new BizException(HttpStatus.BAD_GATEWAY, "没认出金额，请手动填写");
            }
            String time = j.path("time").isTextual()
                && j.path("time").asText().matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}")
                ? j.path("time").asText() : null;
            // A-01：分类从截图直接给出（原来 VISION 不出分类 → 客户端兜底钉死"餐饮"并写进规则库）
            String cat = j.path("category").isTextual() ? j.path("category").asText("") : "";
            return new AiDtos.VisionResult(amount, j.path("merchant").asText(""), time, cat);
        } catch (BizException e) {
            throw e;
        } catch (org.springframework.web.client.RestClientResponseException e) {
            int sc = e.getStatusCode().value();
            if (sc == 401) throw new BizException(HttpStatus.SERVICE_UNAVAILABLE, "AI 密钥不对，联系管理员");
            if (sc == 429) throw new BizException(HttpStatus.TOO_MANY_REQUESTS, "AI 用得太频繁了，歇一会儿");
            log.warn("GLM vision http error: {} {}", sc, e.getResponseBodyAsString());
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 服务开了小差，稍后再试");
        } catch (Exception e) {
            log.warn("GLM vision failed: {}", e.toString());
            throw new BizException(HttpStatus.BAD_GATEWAY, "连不上 AI 服务，稍后再试");
        } finally {
            LIMIT.release();
        }
    }

    private static final String PARSE_SYSTEM = """
        你是记账解析器。把用户的一句话消费解析成账单 JSON。只输出 JSON，禁止 markdown，禁止解释。
        格式：{"amount":数字(>0),"type":"expense或income","merchant":"商户或事项","category":"分类key","note":"备注，可空"}
        category 必须从下面 8 个 key 里选，按语义判断，不要输出 other，除非确实无法归类：
        dining=吃饭/外卖/奶茶/咖啡/食堂/晚饭/午饭/早饭/夜宵/餐厅
        transport=打车/地铁/公交/高铁/加油/共享单车/机票
        shopping=买衣服/数码/网购/淘宝/京东/超市买的商品
        daily=日用品/纸巾/洗衣液/理发/话费
        entertainment=电影/游戏/会员/演出/唱歌
        health=看病/药品/体检
        education=书/课程/学费/文具
        other=实在无法归类
        merchant 缺省时用动作场景（如「午饭」→「午饭」）。金额单位元，type 默认 expense。
        例子：输入「午饭 15 块」→ {"amount":15.0,"type":"expense","merchant":"午饭","category":"dining","note":""}
        输入「打车去机场 80」→ {"amount":80.0,"type":"expense","merchant":"打车","category":"transport","note":""}
        """;

    /** 把客户端本机学到的分类规则注入提示词：AI 侧也知道用户的历史习惯（越用越准） */
    private String buildParseSystem(AiDtos.ParseRequest req) {
        if (req.rules() == null || req.rules().isEmpty()) return PARSE_SYSTEM;
        StringBuilder sb = new StringBuilder(PARSE_SYSTEM);
        sb.append("\n用户已养成的习惯，命中时优先遵循，不要改成别的分类：\n");
        for (String r : req.rules()) {
            if (r != null && !r.isBlank()) sb.append("- ").append(r.trim()).append('\n');
        }
        return sb.toString();
    }

    public AiDtos.ParseResult parse(AiDtos.ParseRequest req) {
        String raw = req.rawText() == null ? "" : req.rawText().trim();
        if (raw.isEmpty() || raw.length() > 100) {
            throw new BizException(HttpStatus.BAD_REQUEST, "说一句要记的账，比如「午饭 15 块」");
        }
        String system = buildParseSystem(req);
        String out = chat(system, raw, 0.1);
        JsonNode j = extractJson(out);
        if (j == null) {
            out = chat(system, raw + "（只输出 JSON）", 0.1); // 重试一次
            j = extractJson(out);
        }
        if (j == null || !j.path("amount").isNumber()) {
            throw new BizException(HttpStatus.BAD_GATEWAY, "没听懂这句话，换个说法试试");
        }
        double amount = j.path("amount").asDouble();
        if (amount <= 0 || amount > 1_000_000) {
            throw new BizException(HttpStatus.BAD_GATEWAY, "没听懂金额，换个说法试试");
        }
        String type = j.path("type").asText("expense");
        if (!type.equals("income")) type = "expense";
        return new AiDtos.ParseResult(
            amount,
            type,
            j.path("merchant").asText(""),
            j.path("category").asText("other"),
            j.path("note").asText("")
        );
    }

    private static final String CHAT_SYSTEM = """
        你是记账 App「闪记」的理财小助手，用户是大学生。回答要短、口语化、直接给数字。
        你能拿到的上下文（今天日期与账户、近6个月统计、最近账单、预算、周期规则）会以 user 消息形式附上。
        需要执行动作时，动作行必须是回复的第一行（随后换行，第二行起是给用户的正文）：
        #ACT#{"actions":[{"fn":"queryTx","params":{"keyword":"可选","category":"可选","month":"yyyy-MM可选"}}]}
        只有本轮需要执行动作时才输出 #ACT# 行；纯问答/纯解释直接输出正文，禁止输出 #ACT#（卡片见下方 #CARD#，不依赖动作行）。
        可用动作：
        - queryTx 查账：{"fn":"queryTx","params":{"keyword":"可选","category":"可选","month":"yyyy-MM可选"}}
        - addTx 记一笔：{"fn":"addTx","params":{"amount":数字,"merchant":"...","category":"key","type":"expense或income"}}
        - trend 趋势对比：{"fn":"trend","params":{"months":6,"category":"可选"}}
        - budget_set 设预算：{"fn":"budget_set","params":{"scope":"total或category","category":"可选","amount":数字}}
        - subscribe 识别并加入固定支出：{"fn":"subscribe","params":{}}
        - tx_update 改已有账单的分类/金额/商户：{"fn":"tx_update","params":{"id":"账单id","category":"分类key可选","amount":数字,"merchant":"商户可选"}}
        - tx_delete 删除账单：{"fn":"tx_delete","params":{"id":"账单id"}}
        分类 key：dining/transport/shopping/daily/entertainment/health/education/other。
        硬性规则：
        - 正文和卡片里的每个数字都必须来自 [上下文]/[对话历史] 或动作返回结果；账本里没有的数字一律不得出现，没有的就说没有，禁止估算或推算。
        - 订阅 / 周期性固定支出的结论只能来自 [周期账单] 或 subscribe 动作的返回结果，禁止自行推断。
          subscribe 表示「识别并加入固定支出」（识别结果会直接入库，用户可撤销），只在用户明确要求识别/添加订阅时才输出；
          用户只是问「我有哪些订阅/固定支出」时，直接按上下文的 [周期账单] 回答，不要输出动作。
        - tx_update / tx_delete 只在用户明确要求改/删、且能从 [上下文]/[对话历史]/queryTx 返回结果里
          唯一定位到一笔账单（拿到它的 id）时才输出；定位不唯一（可能匹配多笔）或没拿到 id 时，
          先反问用户是哪一笔，禁止猜；id 只能用上下文里出现过的账单 id，禁止编造。
        - 输出 tx_update / tx_delete 时，正文只说清改哪一笔、改成什么，用「确认后生效」的口吻，
          不要写「已修改/已删除」——客户端会先弹确认，确认后另有回执。
        给出分类统计结论且有可操作建议时，在正文最后一行单独输出 #CARD# 卡片：它独立于 #ACT#，有无动作都能输出。
        #CARD#{"title":"购物 ¥{金额} · 占{百分比}% · {笔数}笔","lines":["比上月省 ¥{金额}"],"buttons":[{"label":"看看这{笔数}笔","fn":"queryTx","params":{"category":"shopping"}},{"label":"设个¥{金额}预算","fn":"budget_set","params":{"scope":"category","category":"shopping","amount":{金额}}}]}
        示例里的 {金额}/{百分比}/{笔数} 全是占位符，输出时必须替换成上下文里的真实数字，禁止照抄占位符或示例值。
        - 卡片必须是回复的最后一个标记行，后面不要再写任何文字；卡片只用这个 #CARD# 行输出，不要塞进 #ACT# 的 card 字段。
        - buttons 里 fn 只能用 queryTx / budget_set / addTx；没有合适按钮就省略 buttons。
        - 正文里禁止出现字面 #CARD#（会被客户端当成卡片分隔符截断正文）。
        正文引用具体数字时，在数字后面紧跟溯源链接，用户点击可查看对应账单：
        [¥{金额}](shanji-trace:category=dining&month={yyyy-MM})
        链接里的金额用正文实际数字，category/month 从上下文取；上下文里没有的数据不要加链接。
        """;

    public AiDtos.ChatResult chat(AiDtos.ChatRequest req) {
        if (req.messages() == null || req.messages().isEmpty()) {
            throw new BizException(HttpStatus.BAD_REQUEST, "说点什么吧");
        }
        String out = chat(buildChatSystem(req.persona()), buildChatUser(req), 0.4);
        // 兼容 #ACT# 首行协议；JSON 可能跨行（模型 pretty-print），按括号配平切（S5）
        String reply = out;
        java.util.ArrayList<AiDtos.Action> actions = new java.util.ArrayList<>();
        String t = out.trim();
        if (t.startsWith("#ACT#")) {
            int brace = t.indexOf('{');
            int end = brace >= 0 ? jsonEnd(t, brace) : -1;
            JsonNode j = end > 0 ? extractJson(t.substring(brace, end)) : null;
            if (j != null) {
                for (JsonNode a : j.path("actions")) {
                    if (!a.path("fn").asText("").isBlank()) {
                        actions.add(new AiDtos.Action(
                            a.path("fn").asText(),
                            M.convertValue(a.path("params"), M.getTypeFactory().constructMapType(Map.class, String.class, Object.class))
                        ));
                    }
                }
                reply = t.substring(end).trim();
            }
        } else {
            JsonNode j = extractJson(out);
            if (j != null && j.has("reply")) {
                return toChatResult(j, out); // 旧 JSON 协议兜底
            }
        }
        return new AiDtos.ChatResult(sanitizeCardBody(reply), actions);
    }

    /**
     * 从 from 处的 {/［ 起找配平的结束位置（字符串感知，返回结束下标+1）；未配平返回 -1。
     * S5：#ACT# 协议不再假设单行 JSON。
     */
    private static int jsonEnd(String s, int from) {
        int depth = 0;
        boolean inStr = false, esc = false;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') inStr = false;
                continue;
            }
            if (c == '"') inStr = true;
            else if (c == '{' || c == '[') depth++;
            else if (c == '}' || c == ']') {
                depth--;
                if (depth == 0) return i + 1;
            }
        }
        return -1;
    }

    /** #CARD# 卡片分隔符：客户端按「首个 #CARD#」截正文并解卡片（A-17 的转义对象） */
    private static final String CARD_MARK = "#CARD#";

    /**
     * 对话路径的 #CARD# 后处理（A-17，与洞察路径 S6 同款转义）：
     * 客户端 ChatBubble 用 indexOf("#CARD#") 截正文、其后整段当卡片 JSON 解析，
     * 正文里混进字面 #CARD# 会把后面的正文整段吞掉、卡片也解失败。
     * 只放行「行首、其后是纯 JSON 对象」的真卡片行；其余字面标记换成 #CARD （不撞分隔符）。
     */
    private String sanitizeCardBody(String text) {
        int idx = text.lastIndexOf("\n" + CARD_MARK);
        if (idx >= 0) {
            String payload = text.substring(idx + 1 + CARD_MARK.length()).trim();
            if (payload.startsWith("{")) {
                // 必须配平且后面没有杂字：客户端解卡片是拿标记后的整段去 decode，
                // 尾巴里有解释文字就会解失败，连正文一起丢
                int end = jsonEnd(payload, 0);
                JsonNode j = end > 0 && payload.substring(end).trim().isEmpty()
                    ? extractJson(payload) : null;
                if (j != null && j.isObject()) {
                    String body = text.substring(0, idx);
                    return body.replace(CARD_MARK, "#CARD ") + text.substring(idx);
                }
            }
        }
        return text.replace(CARD_MARK, "#CARD ");
    }

    /**
     * 流式正文的 #CARD# 处理器（A-17）：流式没法回改已下发的文本，
     * 只能增量判断——尾部攒住可能是被 chunk 边界截断的标记前缀；
     * 行首 + 后面是 JSON 的标记是真卡片（原样放行），其余字面标记当场转义。
     */
    private static final class CardStream {
        private final StringBuilder pending = new StringBuilder();
        private boolean lineStart = true; // pending 起点是否在行首（决定卡片行判定）
        private boolean pass = false;      // 已确认进入末尾卡片行，后续原样放行

        /** 处理一段增量，返回可直接下发给客户端的文本 */
        String process(String delta) {
            if (pass) return delta;
            pending.append(delta);
            StringBuilder out = new StringBuilder();
            while (true) {
                String buf = pending.toString();
                int idx = buf.indexOf(CARD_MARK);
                if (idx < 0) {
                    int cut = buf.length() - holdLen(buf);
                    out.append(buf, 0, cut);
                    pending.delete(0, cut);
                    break;
                }
                boolean atLineStart = idx == 0 ? lineStart
                    : (buf.charAt(idx - 1) == '\n' || buf.charAt(idx - 1) == '\r');
                if (idx + CARD_MARK.length() >= buf.length()) {
                    // 标记刚到、后面还没内容：攒着，等下一个 chunk 判定真伪
                    out.append(buf, 0, idx);
                    pending.delete(0, idx);
                    break;
                }
                int j = idx + CARD_MARK.length();
                while (j < buf.length() && (buf.charAt(j) == ' ' || buf.charAt(j) == '\t')) j++;
                out.append(buf, 0, idx);
                if (atLineStart && j < buf.length() && buf.charAt(j) == '{') {
                    out.append(buf, idx, buf.length()); // 行首 + 后随 JSON → 真卡片，原样放行
                    pending.setLength(0);
                    pass = true;
                    break;
                }
                out.append("#CARD "); // 字面标记转义（与洞察路径 S6 同款）
                pending.delete(0, idx + CARD_MARK.length());
                refreshLineStart(out);
            }
            refreshLineStart(out);
            return out.toString();
        }

        /** 流结束：尾巴直接下发；仍带完整标记的按字面转义（后面没内容 = 不可能是卡片） */
        String flush() {
            if (pass || pending.length() == 0) return "";
            String tail = pending.toString().replace(CARD_MARK, "#CARD ");
            pending.setLength(0);
            return tail;
        }

        /** 尾部是 #CARD# 真前缀的长度（0~5）：防标记被 chunk 边界截断漏认 */
        private static int holdLen(String s) {
            for (int k = Math.min(CARD_MARK.length() - 1, s.length()); k > 0; k--) {
                if (CARD_MARK.startsWith(s.substring(s.length() - k))) return k;
            }
            return 0;
        }

        /** 已下发文本的末字符决定 pending 起点是否行首（pending 永远紧跟在 out 之后） */
        private void refreshLineStart(StringBuilder out) {
            if (out.length() > 0) {
                char c = out.charAt(out.length() - 1);
                lineStart = c == '\n' || c == '\r';
            }
        }
    }

    /** 流式对话：正文逐段回调；需动作时模型首行输出 #ACT#JSON，服务端吞掉该行改走 onAct */
    public void chatStream(
        AiDtos.ChatRequest req,
        java.util.function.Consumer<String> onDelta,
        java.util.function.Consumer<String> onAct
    ) {
        if (req.messages() == null || req.messages().isEmpty()) {
            throw new BizException(HttpStatus.BAD_REQUEST, "说点什么吧");
        }
        ensureConfigured();
        if (!LIMIT.tryAcquire()) {
            throw new BizException(HttpStatus.TOO_MANY_REQUESTS, "AI 忙不过来，稍后再试");
        }
        try {
            Map<String, Object> body = Map.of(
                "model", model,
                "temperature", 0.4,
                "max_tokens", 2000,
                "stream", true,
                "messages", List.of(
                    Map.of("role", "system", "content", buildChatSystem(req.persona())),
                    Map.of("role", "user", "content", buildChatUser(req))
                )
            );
            final StringBuilder actBuf = new StringBuilder();
            final boolean[] actDone = {false};
            // A-17：正文里的字面 #CARD# 在流式下也要转义（真卡片行放行），增量下发不能回改
            final CardStream cardStream = new CardStream();
            client.post()
                .uri("/chat/completions")
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .body(body)
                .exchange((request, response) -> {
                    try (java.io.BufferedReader r = new java.io.BufferedReader(
                            new java.io.InputStreamReader(response.getBody(), java.nio.charset.StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = r.readLine()) != null) {
                            if (!line.startsWith("data:")) continue;
                            String data = line.substring(5).trim();
                            if (data.isEmpty() || data.equals("[DONE]")) continue;
                            JsonNode n;
                            try { n = M.readTree(data); } catch (Exception e) { continue; }
                            String delta = n.path("choices").path(0).path("delta").path("content").asText("");
                            if (delta.isEmpty()) continue;
                            // DeepSeek 偶发把换行转成字面 HTML 实体
                            delta = delta.replace("&#10;", "\n").replace("&amp;", "&");
                            if (actDone[0]) {
                                onDelta.accept(cardStream.process(delta));
                                continue;
                            }
                            // 首行缓冲：按 JSON 括号配平切（S5），不再等换行——
                            // 模型 pretty-print 的跨行动作 JSON 不会再被腰斩（动作丢 + 正文混 JSON 垃圾）
                            actBuf.append(delta);
                            String buf = actBuf.toString();
                            if (buf.length() < 5 && "#ACT#".startsWith(buf)) {
                                // 还分不清是不是动作行，继续攒
                            } else if (buf.startsWith("#ACT#")) {
                                int brace = buf.indexOf('{');
                                int end = brace >= 0 ? jsonEnd(buf, brace) : -1;
                                if (end > 0) {
                                    actDone[0] = true;
                                    onAct.accept(buf.substring(brace, end));
                                    String rest = buf.substring(end);
                                    if (!rest.isEmpty()) onDelta.accept(cardStream.process(rest));
                                } else if (buf.length() > 4096) {
                                    // 超长未配平：不是动作行，直接放行
                                    actDone[0] = true;
                                    onDelta.accept(cardStream.process(buf));
                                }
                            } else {
                                actDone[0] = true;
                                onDelta.accept(cardStream.process(buf));
                            }
                        }
                        if (!actDone[0] && actBuf.length() > 0) {
                            onDelta.accept(cardStream.process(actBuf.toString()));
                        }
                        // A-17：把攒住的尾巴（截断前缀/孤立标记）补下发，别把正文末尾丢了
                        String tail = cardStream.flush();
                        if (!tail.isEmpty()) onDelta.accept(tail);
                    }
                    return null;
                });
        } catch (BizException e) {
            throw e;
        } catch (org.springframework.web.client.RestClientResponseException e) {
            int sc = e.getStatusCode().value();
            if (sc == 429) throw new BizException(HttpStatus.TOO_MANY_REQUESTS, "AI 用得太频繁了，歇一会儿");
            log.warn("GLM stream http error: {} {}", sc, e.getResponseBodyAsString());
            throw new BizException(HttpStatus.BAD_GATEWAY, "AI 服务开了小差，稍后再试");
        } catch (Exception e) {
            log.warn("GLM stream failed: {}", e.toString());
            throw new BizException(HttpStatus.BAD_GATEWAY, "连不上 AI 服务，稍后再试");
        } finally {
            LIMIT.release();
        }
    }

    private String buildChatSystem(String persona) {
        String system = CHAT_SYSTEM;
        if ("savage".equals(persona)) {
            system = "你说话毒舌但善意，会吐槽用户乱花钱，像 Cleo，最后还是给建议。\n" + system;
        } else if ("gentle".equals(persona)) {
            system = "你温和鼓励，先肯定用户做得好的地方再给建议。\n" + system;
        }
        return system;
    }

    private String buildChatUser(AiDtos.ChatRequest req) {
        StringBuilder sb = new StringBuilder();
        if (req.context() != null && !req.context().isBlank()) {
            sb.append("[上下文]\n").append(req.context()).append("\n\n");
        }
        sb.append("[对话历史]\n");
        for (AiDtos.Message m : req.messages()) {
            sb.append(m.role()).append(": ").append(m.content()).append('\n');
        }
        return sb.toString();
    }

    private AiDtos.ChatResult toChatResult(JsonNode j, String fallback) {
        String reply = j.path("reply").asText(fallback);
        java.util.ArrayList<AiDtos.Action> actions = new java.util.ArrayList<>();
        for (JsonNode a : j.path("actions")) {
            if (!a.path("fn").asText("").isBlank()) {
                actions.add(new AiDtos.Action(
                    a.path("fn").asText(),
                    M.convertValue(a.path("params"), M.getTypeFactory().constructMapType(Map.class, String.class, Object.class))
                ));
            }
        }
        return new AiDtos.ChatResult(sanitizeCardBody(reply), actions);
    }

    private static final String INSIGHT_SYSTEM = """
        你是记账 App「闪记」的理财小助手，用户是大学生。
        根据给定的规则命中事件和统计数据，生成简短人话洞察。只输出正文，禁止 markdown、禁止标题。
        要求：一句话一个要点，最多 3 条，每条不超过 40 字，带具体数字，给一条可执行的小建议。
        数字只能来自给定的 [事件]/[统计]，账本里没有的数字不得出现，禁止估算或编造。
        """;

    /**
     * 统计页洞察（F22，方案A）：AI 只输出一个卡片 JSON，正文由 lines 在服务端拼出——
     * 正文与卡片不再各写一遍，从根上消灭「正文与卡片重复」（提示词约束语义去重已证明无效）。
     */
    private static final String INSIGHT_CARD_SYSTEM = """
        你是记账 App「闪记」的理财小助手，用户是大学生。
        根据给定的规则命中事件和统计数据生成洞察。只输出一个 JSON 对象，
        不要 JSON 之外的任何文字、不要解释、不要 markdown 围栏、不要代码块：
        {"lines":["要点1","要点2"],"title":"下一步行动短结论","buttons":[{"label":"按钮文字","fn":"queryTx","params":{"category":"分类key","month":"yyyy-MM"}}]}
        要求：
        - lines：2~3 条正文要点，每条不超过 45 字，带具体数字，给一条可执行的小建议；这就是用户看到的正文
        - 引用 [统计] 里的分类金额时，在数字后面紧跟溯源链接（用户点击可查看对应账单明细）：
          [¥{金额}](shanji-trace:category={分类key}&month={yyyy-MM})
          month 用 [统计] 里给出的月份，category 用 [统计] 括号里的分类 key（如 dining）；[统计] 里没有的数字不要加链接
        - title：正文没写的下一步动作短结论（20 字以内），禁止把 lines 里的句子换个说法再写一遍
        - buttons：可选的操作按钮，没有合适的就给空数组 []
        - 数字只能来自给定的 [事件]/[统计]，账本里没有的数字不得出现，禁止估算或编造
        - buttons 的 fn 只能是 queryTx / budget_set / addTx；params 只用 category/month/keyword/scope/amount
        - 占位符 {xxx} 必须替换成真实值，禁止照抄示例
        """;

    /** 方案A：把 AI 的卡片 JSON 组装成「正文 + #CARD#(仅 title/buttons)」协议文本 */
    private String buildInsightCardReply(String out) {
        JsonNode card = extractJson(out);
        if (card == null || !card.path("lines").isArray()) return null;
        StringBuilder body = new StringBuilder();
        for (JsonNode l : card.path("lines")) {
            String line = l.asText("").trim();
            // S6：正文里的字面 #CARD# 会截断客户端拆分，换成 #CARD 避免撞协议分隔符
            if (!line.isEmpty()) body.append(line.replace("#CARD#", "#CARD ")).append('\n');
        }
        if (body.isEmpty()) return null;
        // lines 已经是正文，卡片只留 title + buttons，不再重复渲染一遍
        JsonNode btns = card.path("buttons");
        String title = card.path("title").asText("").trim();
        if (title.isEmpty()) {
            // S7：空标题取首条要点截 20 字，不输出空标题卡片
            String first = card.path("lines").path(0).asText("").trim();
            title = first.length() > 20 ? first.substring(0, 20) : first;
        }
        String cardJson = "{\"title\":" + quoteJson(title)
            + ",\"buttons\":" + (btns.isArray() ? btns.toString() : "[]") + "}";
        return body.toString().trim() + "\n#CARD#" + cardJson;
    }

    private String quoteJson(String s) {
        try {
            return M.writeValueAsString(s);
        } catch (Exception e) {
            return "\"\"";
        }
    }

    public AiDtos.InsightResult insight(AiDtos.InsightRequest req) {
        boolean statCard = "insight".equals(req.kind());
        StringBuilder sb = new StringBuilder();
        if (req.persona() != null && req.persona().equals("savage")) {
            sb.append("语气：毒舌但善意。\n");
        }
        // 主动式推送的两种任务：明确告诉模型要产出什么，否则它只会泛泛复述统计
        String task = null;
        if ("weekly_report".equals(req.kind())) {
            task = "这是每周一早上推给用户的周报，回顾上周（周一到周日，不是刚开始的本周），写 3 条以内："
                + "上周花了多少、比前一周多还是少、上周哪一类花得最多，每条带具体数字，最后一句给个可执行的小建议。";
        } else if ("budget_over".equals(req.kind())) {
            task = "用户的预算刚被超出，写一条 20 字以内、能立刻执行的省钱建议，带具体数字，不要说教。";
        }
        if (task != null) sb.append("[任务]\n").append(task).append('\n');
        sb.append("[事件]\n");
        if (req.ruleHits() != null) {
            for (String h : req.ruleHits()) sb.append("- ").append(h).append('\n');
        }
        if (req.stats() != null && !req.stats().isBlank()) {
            sb.append("[统计]\n").append(req.stats()).append('\n');
        }
        String out = chat(statCard ? INSIGHT_CARD_SYSTEM : INSIGHT_SYSTEM, sb.toString(), 0.6);
        // 抽正文，去围栏和 HTML 实体换行
        String t = out;
        if (t.startsWith("```")) t = t.replaceAll("^```[a-z]*\\n?|\\n?```$", "").trim();
        t = t.replace("&#10;", "\n").replace("&amp;", "&").trim();
        if (t.isBlank()) throw new BizException(HttpStatus.BAD_GATEWAY, "AI 没回话，稍后再试");
        // 洞察卡：优先按卡片 JSON 组装；模型没按格式输出时退回纯正文（无卡片）
        String reply = statCard ? buildInsightCardReply(t) : null;
        if (reply == null) {
            // S7：退回路径若原文是没解析成功的 JSON 骨架，别把裸 JSON 展示给用户
            reply = statCard && t.startsWith("{")
                ? "这次没整理出要点，点「重新生成」再试一次。" : t;
        }
        // 洞察卡带链接和 #CARD# 行，给足余量；通知类仍是纯短文案
        int limit = statCard ? 1500 : 500;
        if (reply.length() > limit) {
            // S7：先按 #CARD# 分界——只截正文段，卡片 JSON 不腰斩（否则按钮全丢）
            int idx = reply.indexOf("\n#CARD#");
            if (idx >= 0) {
                String bodyPart = reply.substring(0, idx);
                reply = (bodyPart.length() > limit ? bodyPart.substring(0, limit) : bodyPart)
                    + reply.substring(idx);
            } else {
                reply = reply.substring(0, limit);
            }
        }
        return new AiDtos.InsightResult(reply);
    }

    private static final String SUBSCRIBE_SCAN_SYSTEM = """
        你是记账 App「闪记」的订阅识别器。输入是用户近几个月的账单流水，每行格式：
        yyyy-MM-dd|商户名|金额|分类key|账户id
        识别「订阅 / 固定支出」两类：
        1) 按月扣的：同一商户连续 3 个月以上每月都出现、且金额基本稳定的支出，如视频会员、话费、云盘、房租；
        2) 一年一扣的年付：如年费会员、域名、健身年卡、大会员年费（流水里一年只出现一次）。
        只输出一个 JSON 数组，不要解释、不要 markdown 围栏、不要代码块：
        [{"name":"商户名","amount":金额(数字),"category":"分类key","cycle":"monthly","dayOfMonth":15,"dueMonth":0}]
        规则：
        - 按月扣的填 cycle=monthly；年付的填 cycle=yearly 并给 dueMonth（1~12，该笔年费实际出现的月份）
        - amount：monthly 填月均金额，yearly 填那笔年费的金额
        - 流水里没有连续 3 个月出现的商户，不要输出 monthly；不确定的宁可不输出；没有就返回 []
        - dayOfMonth 取最近一笔账单的日期几号（1~31）
        - category 沿用账单行里的分类 key（dining/transport/shopping/daily/entertainment/health/education/other），不要改
        - [已识别，跳过] 里列出的商户已存在，直接跳过
        - 结果最多 30 条
        """;

    /** 摘要里的一笔账单（已按日期升序存入） */
    private record BillRow(java.time.LocalDate date, double amount, String accountId) {}

    /** 两个商户名是否指向同一商户：精确优先，其次互为包含（≥2 字才允许，防短词误配） */
    private boolean nameMatches(String a, String b) {
        String x = a.trim().toLowerCase(), y = b.trim().toLowerCase();
        if (x.isEmpty() || y.isEmpty()) return false;
        if (x.equals(y)) return true;
        return x.length() >= 2 && y.length() >= 2 && (x.contains(y) || y.contains(x));
    }

    /** 按商户匹配账单行：精确优先；互为包含的多个分组全部合并（S2：星巴克 + 星巴克臻选 各算各的会漏订阅） */
    private java.util.List<BillRow> matchBills(
        java.util.Map<String, java.util.List<BillRow>> byMerchant, String name) {
        String n = name.trim().toLowerCase();
        if (n.isEmpty()) return java.util.List.of();
        java.util.List<BillRow> direct = byMerchant.get(n);
        if (direct != null) return direct;
        java.util.ArrayList<BillRow> all = new java.util.ArrayList<>();
        for (var e : byMerchant.entrySet()) {
            if (nameMatches(e.getKey(), n)) all.addAll(e.getValue());
        }
        if (!all.isEmpty()) all.sort(java.util.Comparator.comparing(BillRow::date));
        return all;
    }

    /** 账单里商户出现的最长连续月数 */
    private int bestMonthRun(java.util.List<BillRow> rows) {
        java.util.TreeSet<java.time.YearMonth> ms = new java.util.TreeSet<>();
        for (BillRow r : rows) ms.add(java.time.YearMonth.from(r.date()));
        int best = 0, run = 0;
        java.time.YearMonth prev = null;
        for (java.time.YearMonth m : ms) {
            run = (prev != null && m.equals(prev.plusMonths(1))) ? run + 1 : 1;
            if (run > best) best = run;
            prev = m;
        }
        return best;
    }

    /** 订阅识别（F7）：语义判断交给 AI，服务端做连续性/存在性校验，客户端在调用失败时才降级本地规则 */
    public AiDtos.SubscribeScanResult subscribeScan(AiDtos.SubscribeScanRequest req) {
        String summary = req.txSummary() == null ? "" : req.txSummary().trim();
        if (summary.isEmpty()) {
            throw new BizException(HttpStatus.BAD_REQUEST, "没有可分析的账单");
        }
        if (summary.length() > 60_000) summary = summary.substring(0, 60_000);

        // 解析摘要 → 商户(小写) → 账单列表（按日期升序）
        java.util.Map<String, java.util.List<BillRow>> byMerchant = new java.util.LinkedHashMap<>();
        for (String line : summary.split("\n")) {
            String[] p = line.split("\\|", -1);
            if (p.length < 4) continue;
            java.time.LocalDate d;
            double amt;
            try {
                d = java.time.LocalDate.parse(p[0].trim());
                amt = Double.parseDouble(p[2].trim().replace("¥", ""));
            } catch (Exception ex) {
                continue;
            }
            String m = p[1].trim().toLowerCase();
            if (m.isEmpty()) continue;
            String acc = p.length >= 5 ? p[4].trim() : "";
            byMerchant.computeIfAbsent(m, k -> new java.util.ArrayList<>())
                .add(new BillRow(d, amt, acc));
        }
        byMerchant.values().forEach(list -> list.sort(java.util.Comparator.comparing(BillRow::date)));

        StringBuilder sb = new StringBuilder("[账单流水]\n").append(summary).append('\n');
        if (req.existing() != null && !req.existing().isEmpty()) {
            sb.append("[已识别，跳过]\n").append(String.join("、", req.existing())).append('\n');
        }
        String out = chat(SUBSCRIBE_SCAN_SYSTEM, sb.toString(), 0.2);
        JsonNode arr = extractJsonArray(out);
        java.util.ArrayList<AiDtos.SubscribeScanItem> items = new java.util.ArrayList<>();
        if (arr != null && arr.isArray()) {
            java.util.Set<String> cats = java.util.Set.of(
                "dining", "transport", "shopping", "daily", "entertainment", "health", "education", "other");
            for (JsonNode n : arr) {
                if (items.size() >= 30) break;
                String name = n.path("name").asText("").trim();
                double amount = n.path("amount").asDouble(0);
                if (name.isEmpty() || name.length() > 30 || amount <= 0 || amount > 1_000_000) continue;
                // 存在性校验：摘要里找不到该商户 → 模型幻觉，丢弃
                java.util.List<BillRow> rows = matchBills(byMerchant, name);
                if (rows.isEmpty()) continue;
                // 已有订阅直接跳过（不只靠提示词）
                if (req.existing() != null &&
                    req.existing().stream().anyMatch(e -> nameMatches(e, name))) continue;
                String cat = n.path("category").asText("other");
                if (!cats.contains(cat)) cat = "other";
                String cycle = n.path("cycle").asText("monthly");
                if (!cycle.equals("yearly")) cycle = "monthly";
                int day = n.path("dayOfMonth").asInt(1);
                if (day < 1 || day > 31) day = 1;
                int dueMonth = n.path("dueMonth").asInt(0);
                if (cycle.equals("yearly")) {
                    // 年付校验：摘要窗口只有几个月，验不了「连续」；至少要真出现过，
                    // dueMonth 与实际出现月份对不上时用最近一笔的月份纠正
                    // （dueMonth 后面还会被改写，lambda 里要用 effectively final 的副本）
                    final int dm = dueMonth;
                    boolean monthMatch = rows.stream().anyMatch(r -> r.date().getMonthValue() == dm);
                    if (!monthMatch) dueMonth = rows.get(rows.size() - 1).date().getMonthValue();
                } else {
                    // 连续性校验（G4）：不足连续 3 个月直接丢弃，防到期提醒变噪音
                    if (bestMonthRun(rows) < 3) continue;
                    if (dueMonth < 0 || dueMonth > 12) dueMonth = 0;
                }
                String accountId = rows.get(rows.size() - 1).accountId();  // 回填账单真实账户（G5）
                // S1：amount/dayOfMonth 与真实账单交叉校验——金额偏离均值 ±30% 用均值纠正，
                // 扣款日直接取最近一笔账单的日期（模型张冠李戴的值不出站，客户端不加校验直达 recurring 表）
                double avg = rows.stream().mapToDouble(BillRow::amount).average().orElse(amount);
                if (amount <= 0 || Math.abs(amount - avg) > avg * 0.3) {
                    amount = Math.round(avg * 100) / 100.0;
                }
                day = rows.get(rows.size() - 1).date().getDayOfMonth();
                items.add(new AiDtos.SubscribeScanItem(name, amount, cat, cycle, day, dueMonth, accountId));
            }
        }
        return new AiDtos.SubscribeScanResult(items);
    }
}

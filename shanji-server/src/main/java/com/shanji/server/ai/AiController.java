package com.shanji.server.ai;

import com.shanji.server.common.ApiResponse;
import com.shanji.server.common.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

@Slf4j
@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiController {

    /**
     * 限流类错误的机器可读码（A-09）：客户端看 errorCode 判「AI 忙」，
     * 不再去 message 里找「频繁」「忙不过来」这类文案——文案一改客户端就失效，v1.20 前就是这么坏的。
     */
    public static final String ERROR_AI_BUSY = "AI_BUSY";

    private final GenerationMeter meter;
    private final AiService aiService;
    private final AiTaskService taskService;
    /** v1.29 读类工具审计（工具调用可追溯） */
    private final AiToolAuditRepo auditRepo;
    /** v1.33 外部 MCP 工具健康度/熔断（成功率代替采纳率） */
    private final AiToolHealthService health;

    /** 自然语言/语音记账解析 */
    @PostMapping("/parse")
    public ApiResponse<AiDtos.ParseResult> parse(@RequestBody AiDtos.ParseRequest req) {
        return ApiResponse.ok(meter.sync(currentUser(), () -> aiService.parse(req)));
    }

    /** 截图识别（多模态）：客户端压缩上传 base64，服务端持 key 调视觉模型 */
    @PostMapping("/vision")
    public ApiResponse<AiDtos.VisionResult> vision(@RequestBody AiDtos.VisionRequest req) {
        return ApiResponse.ok(meter.sync(currentUser(), () -> aiService.vision(req)));
    }

    /**
     * 对话查账/记账（**非流式**）。
     *
     * A-10：这条已经是死路径——v1.21 的新客户端只用 `/chat/task` + `/chat/stream/{id}`
     * （流式 + 断点续传），客户端 `AiClient.chat` / `AiApi.chat` 已删除（v1.24），全仓无调用点。
     * 端点保留不删：线上还有旧 APK 在发它，删了会让老用户「AI 问答」直接 404。
     * 内部那套旧 JSON 协议兜底（模型回 {"reply":...} 而不是纯文本）同理保留，只作兼容层。
     */
    @Deprecated
    @PostMapping("/chat")
    public ApiResponse<AiDtos.ChatResult> chat(@RequestBody AiDtos.ChatRequest req) {
        return ApiResponse.ok(meter.sync(currentUser(), () -> aiService.chat(req)));
    }

    /**
     * 启动后台生成任务，立即返回 messageId。
     * 生成在服务端线程池执行，客户端断开/切会话/杀进程都不取消（规则1）。
     */
    @PostMapping("/chat/task")
    public ApiResponse<String> startTask(@RequestBody AiDtos.ChatRequest req) {
        var owner = currentUser();
        return ApiResponse.ok(meter.submit(owner, refund -> taskService.start(req, owner, refund)));
    }

    private static Long currentUser() {
        var auth = org.springframework.security.core.context.SecurityContextHolder
            .getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Long id ? id : null;
    }

    /**
     * SSE 断点续传读取：
     * - offset = 客户端已收到的正文字符数，服务端只补发缺失部分（规则5）；
     * - 任务已完成 → 补发剩余内容后直接发 done 关闭（"任务早已完成直接拉完整消息"）；
     * - 任务仍在生成 → 补发后挂起等待，增量实时推送；
     * - 写失败（客户端断开）只结束本连接，生成继续。
     * 协议：event: act|delta|done，data 行按 SSE 规范拼接；": ping" 为保活注释。
     * 同步写 HttpServletResponse（不走异步 dispatch，避免 Security ThreadLocal 丢失 → 403）。
     */
    @GetMapping(value = "/chat/stream/{id}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public void stream(@PathVariable String id,
                       @RequestParam(defaultValue = "0") long offset,
                       jakarta.servlet.http.HttpServletResponse resp) throws java.io.IOException {
        resp.setContentType("text/event-stream;charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store, no-transform");
        resp.setHeader("X-Accel-Buffering", "no");
        java.io.OutputStream out = resp.getOutputStream();

        AiTaskService.StreamTask task = taskService.get(id, currentUser());
        if (task == null) {
            // 任务不存在（过期/服务端重启）：明确告知客户端放弃续传
            write(out, "event: expired\ndata: 任务已失效\n\n");
            out.flush();
            return;
        }

        long sent = Math.max(0, offset);
        boolean actSent = offset > 0; // act 恒在正文之前下发：offset>0 说明客户端已拿到过
        try {
            while (true) {
                String act = null;
                String delta = null;
                boolean done;
                String status = null;
                boolean waited = false;
                synchronized (task) {
                    // 内层循环：wait 醒来后就地重取，避免拿等待前的旧值多空转一轮
                    while (true) {
                        if (!actSent && task.act != null) act = task.act;
                        String c = task.content.toString();
                        if (c.length() > sent) {
                            delta = c.substring((int) sent);
                            sent = c.length();
                        }
                        done = task.done;
                        if (done) status = task.status; // A-02：status 在 done 之前写入，此处读到的即终态
                        if (act != null || delta != null || done) break;
                        if (waited) break; // 超时醒来仍无数据 → 出去发 ping
                        waited = true;
                        task.wait(20_000); // 心跳周期：超时醒来发 ping，通知醒来有增量
                    }
                }
                if (act != null) {
                    writeData(out, "act", act);
                    actSent = true;
                }
                if (delta != null) writeData(out, "delta", delta);
                if (done) {
                    // A-02：done 事件带 status（"ok"|"error"），客户端据此区分成功/失败终态；
                    // 旧客户端忽略 data 行，格式向后兼容
                    writeData(out, "done", "{\"status\":\"" + status + "\",\"promptTokens\":" + task.promptTokens + ",\"completionTokens\":" + task.completionTokens + "}");
                    out.flush();
                    return;
                }
                if (act == null && delta == null) {
                    write(out, ": ping\n\n"); // 保活 + 探测死连接
                }
                out.flush();
            }
        } catch (java.io.IOException e) {
            // 客户端断开：任务继续生成，结果留在服务端等续传（规则1）
            log.debug("AI stream disconnected");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 洞察卡 / 月度报告文案 */
    @PostMapping("/insight")
    public ApiResponse<AiDtos.InsightResult> insight(@RequestBody AiDtos.InsightRequest req) {
        return ApiResponse.ok(meter.sync(currentUser(), () -> aiService.insight(req)));
    }

    /** 订阅识别（F7）：账单摘要 → AI 语义判断固定支出，客户端失败时才降级本地规则 */
    @PostMapping("/subscribe-scan")
    public ApiResponse<AiDtos.SubscribeScanResult> subscribeScan(@RequestBody AiDtos.SubscribeScanRequest req) {
        return ApiResponse.ok(meter.sync(currentUser(), () -> aiService.subscribeScan(req)));
    }

    /**
     * 重复账单语义复核（档二①）：客户端本地规则先筛候选，AI 只判「是不是同一笔被记了两次」。
     * 服务端不判决、不合并，返回的只是建议——客户端必须做建议式 UI（高亮 + 用户确认）。
     */
    @PostMapping("/duplicate-scan")
    public ApiResponse<AiDtos.DuplicateScanResult> duplicateScan(@RequestBody AiDtos.DuplicateScanRequest req) {
        return ApiResponse.ok(meter.sync(currentUser(), () -> aiService.duplicateScan(req)));
    }

    /** 批量归类建议（档二②）：index 对齐 + 白名单校验，客户端自己决定是否写回（AI 建议不直接落库） */
    @PostMapping("/classify-batch")
    public ApiResponse<AiDtos.ClassifyBatchResult> classifyBatch(@RequestBody AiDtos.ClassifyBatchRequest req) {
        return ApiResponse.ok(meter.sync(currentUser(), () -> aiService.classifyBatch(req)));
    }

    /** 语义化搜索查询计划（N4）：AI 只出查询条件，客户端本地过滤（零幻觉、账本数据不出端） */
    @PostMapping("/search-plan")
    public ApiResponse<AiDtos.SearchPlanResult> searchPlan(@RequestBody AiDtos.SearchPlanRequest req) {
        return ApiResponse.ok(meter.sync(currentUser(), () -> aiService.searchPlan(req)));
    }

    /**
     * AI 端点专用的业务异常处理（A-09）。
     * 为什么不在 GlobalExceptionHandler 里改：那是全局出口、不在本轮可改文件范围内，
     * 在控制器里局部 @ExceptionHandler 优先级更高、改动面最小，行为与全局处理器完全一致，
     * 只是限流类错误（429）额外带上 errorCode=AI_BUSY 供客户端结构化判定。
     */
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBiz(BizException e) {
        String errorCode = e instanceof PublicQuota.Exhausted ? "AI_QUOTA"
            : e.getStatus() == HttpStatus.TOO_MANY_REQUESTS ? ERROR_AI_BUSY : null;
        return ResponseEntity.status(e.getStatus())
            .body(ApiResponse.error(e.getStatus().value(), e.getMsg(), errorCode));
    }

    private void write(java.io.OutputStream out, String s) throws java.io.IOException {
        out.write(s.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * v1.29 读类工具审计：服务端替用户跑过的工具调用（服务端直跑的那部分）。
     *
     * 写类工具回客户端执行、由客户端 tool_calls 表落账，两边合起来才是 100% 可追溯。
     * 未登录（没带 JWT）直接返回空列表：这不是错误，只是没有可归属的用户。
     */
    public record ToolAuditRow(long id, String tool, String args, int resultLen, long at) {}

    @GetMapping("/tool-audit")
    public ApiResponse<java.util.List<ToolAuditRow>> toolAudit(
            @RequestParam(defaultValue = "20") int limit) {
        var auth = org.springframework.security.core.context.SecurityContextHolder
            .getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Long userId)) {
            return ApiResponse.ok(java.util.List.of());
        }
        int n = Math.max(1, Math.min(limit, 50));
        return ApiResponse.ok(auditRepo.findTop50ByUserIdOrderByAtDesc(userId).stream()
            .limit(n)
            .map(e -> new ToolAuditRow(e.getId(), e.getToolName(), e.getArgs(), e.getResultLen(), e.getAt()))
            .toList());
    }

    /**
     * 外部 MCP 工具健康度（v1.33，v1.34 增加自动恢复字段）。
     *
     * <p>外部工具是服务端自动执行的只读工具，用户没有「采纳/拒绝」动作，所以用成功率代替采纳率；
     * {@code rate} 是窗口内成功百分比，{@code tripped=true} 表示该工具已熔断、不再下发给模型。
     *
     * <p>自动恢复字段（v1.34，只增不改，老客户端可继续忽略）：
     * {@code tripCount} 连续熔断次数、{@code trippedAt} 本次熔断时刻、
     * {@code autoRestoreAt} 预计自动恢复时刻（未熔断为 0）、
     * {@code autoRestored} 本次请求是否刚刚执行了自动恢复。
     * 未登录返回空 tools（与 tool-audit 一致：不是错误，只是没有可归属的用户）。
     */
    @GetMapping("/tool-health")
    public ApiResponse<java.util.Map<String, Object>> toolHealth() {
        var data = new java.util.LinkedHashMap<String, Object>();
        data.put("windowDays", AiToolHealthService.WINDOW_DAYS);
        data.put("minCalls", AiToolHealthService.MIN_CALLS);
        data.put("minRate", AiToolHealthService.MIN_RATE);
        var auth = org.springframework.security.core.context.SecurityContextHolder
            .getContext().getAuthentication();
        var tools = new java.util.ArrayList<java.util.Map<String, Object>>();
        if (auth != null && auth.getPrincipal() instanceof Long userId) {
            for (var h : health.external(userId).values()) {
                var row = new java.util.LinkedHashMap<String, Object>();
                row.put("name", h.name());
                row.put("calls", h.calls());
                row.put("ok", h.ok());
                row.put("error", h.error());
                row.put("rate", h.rate());
                row.put("tripped", h.tripped());
                row.put("resetAt", h.resetAt());
                row.put("lastAt", h.lastAt());
                // v1.34：熔断原因与自动恢复信息；旧字段保持原样，老客户端可安全忽略新字段
                row.put("tripReason", h.tripReason());
                row.put("tripCount", h.tripCount());
                row.put("trippedAt", h.trippedAt());
                row.put("autoRestoreAt", h.autoRestoreAt());
                row.put("autoRestored", h.autoRestored());
                tools.add(row);
            }
        }
        data.put("tools", tools);
        return ApiResponse.ok(data);
    }

    /**
     * 手动恢复被熔断的工具（v1.33）。
     *
     * <p>恢复只把统计窗口起点推到当前时刻，不删历史审计：作用域是"重新开始统计"，
     * 不是把失败记录抹掉后继续拿旧数据判死刑。
     */
    @PostMapping("/tool-health/{name}/reset")
    public ApiResponse<java.util.Map<String, Object>> resetTool(@PathVariable String name) {
        var auth = org.springframework.security.core.context.SecurityContextHolder
            .getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Long userId)) {
            return ApiResponse.error(401, "未登录");
        }
        // 工具名会进审计表与状态表（VARCHAR(64)），空/超长的不是合法工具名，不该落库
        if (name == null || name.isBlank() || name.length() > 64) {
            return ApiResponse.error(400, "工具名不合法");
        }
        health.reset(userId, name);
        return ApiResponse.ok(java.util.Map.of("reset", true, "name", name));
    }

    /** delta 可能含换行：按 SSE 规范拆成多行 data，客户端用 \n 拼回 */
    private void writeData(java.io.OutputStream out, String event, String data) throws java.io.IOException {
        StringBuilder sb = new StringBuilder("event: ").append(event).append('\n');
        String[] lines = data.split("\n", -1);
        for (String line : lines) sb.append("data: ").append(line).append('\n');
        sb.append('\n');
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
    }
}

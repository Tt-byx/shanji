package com.shanji.server.ai;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * v1.33 外部 MCP 工具健康度 + 熔断。
 *
 * <p><b>口径</b>：外部工具是服务端<b>自动执行</b>的只读工具，用户没有「采纳/拒绝」这一动作，
 * 所以这里用<b>成功率</b>代替采纳率——采纳率衡量"这个工具对用户有没有用"，
 * 而外部只读工具只关心"调用能不能跑通"，成功率才是可观测且可自动计算的信号。
 *
 * <p>成功率过低就熔断：该工具不再下发给模型（模型看不到就不会再调），失败率不会继续恶化；
 * 用户可在 App「工具健康度」里手动恢复，恢复只把统计窗口起点推到当前时刻，
 * 不删除历史审计——审计仍然是"服务端替用户跑了什么"的完整留痕。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiToolHealthService {

    /** 样本门槛：少于 5 次调用的成功率只是噪声，不能据此熔断一个工具 */
    public static final int MIN_CALLS = 5;
    /** 成功率低于 60% 就判为不可靠（失败过半） */
    public static final int MIN_RATE = 60;
    /** 统计窗口：最近 30 天 */
    public static final int WINDOW_DAYS = 30;

    private static final long WINDOW_MS = WINDOW_DAYS * 24L * 60 * 60 * 1000;
    /** trip_reason 列宽，超长原因要截断，否则写入失败会让熔断静默失效 */
    private static final int REASON_MAX = 200;

    private final AiToolAuditRepo auditRepo;
    private final AiToolStateRepo stateRepo;

    /**
     * 一个外部工具当前的健康度。
     *
     * @param rate 百分比整数（0–100）；calls==0 时为 100，避免"没调用过"被当成"全失败"
     * @param resetAt 最近一次手动恢复的时刻；0 = 从未恢复
     * @param lastAt 窗口内最近一次调用的时刻；0 = 窗口内没调用过
     */
    public record ToolHealth(String name, int calls, int ok, int error, int rate,
                             boolean tripped, long resetAt, long lastAt) {}

    // ------------------------------------------------------------- 口径

    /** 统计窗口起点 = max(now - 30 天, resetAt, 0)：手动恢复后只看恢复之后的调用 */
    public long since(Long userId, String toolName) {
        return since(stateRepo.findByUserIdAndToolName(userId, toolName).orElse(null));
    }

    private static long since(AiToolStateEntity state) {
        long windowStart = System.currentTimeMillis() - WINDOW_MS;
        return Math.max(Math.max(windowStart, resetAt(state)), 0L);
    }

    private static long resetAt(AiToolStateEntity state) {
        return state == null || state.getResetAt() == null ? 0L : state.getResetAt();
    }

    /** 成功率百分比：没有样本按 100 处理 */
    private static int rate(int calls, int ok) {
        if (calls == 0) return 100;
        return (int) Math.round(ok * 100.0 / calls);
    }

    // ------------------------------------------------------------- 查询

    public ToolHealth health(Long userId, String toolName) {
        var state = stateRepo.findByUserIdAndToolName(userId, toolName).orElse(null);
        long since = since(state);
        // 计数交给 SQL 聚合，不把审计行整批捞回来；lastAt 单独取最近一条
        int calls = (int) auditRepo.countByUserIdAndToolNameAndAtGreaterThanEqual(userId, toolName, since);
        int ok = (int) auditRepo.countByUserIdAndToolNameAndOkAndAtGreaterThanEqual(userId, toolName, 1, since);
        var recent = auditRepo.findByUserIdAndToolNameAndAtGreaterThanEqualOrderByAtDesc(userId, toolName, since);
        long lastAt = recent.isEmpty() ? 0L : recent.get(0).getAt();
        return new ToolHealth(toolName, calls, ok, calls - ok, rate(calls, ok),
            tripped(state), resetAt(state), lastAt);
    }

    public boolean tripped(Long userId, String toolName) {
        return tripped(stateRepo.findByUserIdAndToolName(userId, toolName).orElse(null));
    }

    private static boolean tripped(AiToolStateEntity state) {
        // reset() 会把 tripped_at 清成 null，这里再判一次先后，历史脏数据（reset 后残留 tripped_at）也不会误熔断
        return state != null && state.getTrippedAt() != null
            && (state.getResetAt() == null || state.getTrippedAt() > state.getResetAt());
    }

    // ------------------------------------------------------------- 熔断 / 恢复

    /** 每次下发工具前调用：够样本且成功率过低就落熔断状态，并返回熔断后的健康度 */
    public ToolHealth evaluateAndTrip(Long userId, String toolName) {
        var h = health(userId, toolName);
        if (h.tripped() || h.calls() < MIN_CALLS || h.rate() >= MIN_RATE) return h;
        long now = System.currentTimeMillis();
        var state = stateRepo.findByUserIdAndToolName(userId, toolName)
            .orElseGet(() -> AiToolStateEntity.builder().userId(userId).toolName(toolName).build());
        state.setTrippedAt(now);
        state.setTripReason(cut("近 " + WINDOW_DAYS + " 天 " + h.calls() + " 次调用里失败 "
            + h.error() + " 次（成功率 " + h.rate() + "%）"));
        // resetAt 保持原值：窗口起点只能由用户手动恢复推进，不能被熔断动作本身改写
        stateRepo.save(state);
        log.info("mcp tool tripped user={} tool={} calls={} error={} rate={}",
            userId, toolName, h.calls(), h.error(), h.rate());
        return new ToolHealth(h.name(), h.calls(), h.ok(), h.error(), h.rate(),
            true, h.resetAt(), h.lastAt());
    }

    /** 用户手动恢复：清熔断标记，并把统计窗口起点推到 now */
    public void reset(Long userId, String toolName) {
        var state = stateRepo.findByUserIdAndToolName(userId, toolName)
            .orElseGet(() -> AiToolStateEntity.builder().userId(userId).toolName(toolName).build());
        state.setTrippedAt(null);
        state.setTripReason("");
        state.setResetAt(System.currentTimeMillis());
        stateRepo.save(state);
        log.info("mcp tool health reset user={} tool={}", userId, toolName);
    }

    // ------------------------------------------------------------- App 面板

    /**
     * App「工具健康度」：窗口内出现过的每个外部工具，评估一次再返回。
     *
     * <p>只保留 {@code mcp_} 前缀——闪记自己的读工具（query_tx/trend…）由服务端代码实现，
     * 不存在"第三方不可靠"的问题，也不该出现在这里让用户去恢复。
     *
     * <p>面板本身就是评估入口：打开健康度时顺手把刚变差的工具熔断，并用评估后的结果返回。
     * 否则熔断只发生在"对话拉工具列表"这一条路径上，用户从面板永远看不到刚变差的工具，
     * 也没法只靠一个 HTTP 请求验证熔断逻辑。
     *
     * <p>先一次取回该用户窗口内的全部审计行再在 Java 里取工具名：
     * 派生查询没法按前缀过滤，而工具数量很少，为每个工具各查一次反而更慢。
     */
    public Map<String, ToolHealth> external(Long userId) {
        long windowStart = System.currentTimeMillis() - WINDOW_MS;
        var rows = auditRepo.findByUserIdAndAtGreaterThanEqualOrderByAtDesc(userId, windowStart);
        var names = rows.stream()
            .map(AiToolAuditEntity::getToolName)
            .filter(n -> n != null && n.startsWith("mcp_"))
            .distinct()
            .sorted() // 按工具名排序：面板顺序稳定，不会因为最近调用时间变化而跳动
            .toList();
        var out = new LinkedHashMap<String, ToolHealth>();
        for (String name : names) {
            // 评估内部会按 max(30 天, resetAt) 重新取窗口，比直接拿审计行算更准
            out.put(name, evaluateAndTrip(userId, name));
        }
        return out;
    }

    private static String cut(String s) {
        if (s == null) return "";
        return s.length() > REASON_MAX ? s.substring(0, REASON_MAX) : s;
    }
}
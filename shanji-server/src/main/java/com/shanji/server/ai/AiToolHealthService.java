package com.shanji.server.ai;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * v1.33 外部 MCP 工具健康度 + 熔断；v1.34 增加冷却自动恢复 + 指数退避。
 *
 * <p><b>口径</b>：外部工具是服务端<b>自动执行</b>的只读工具，用户没有「采纳/拒绝」这一动作，
 * 所以这里用<b>成功率</b>代替采纳率——采纳率衡量"这个工具对用户有没有用"，
 * 而外部只读工具只关心"调用能不能跑通"，成功率才是可观测且可自动计算的信号。
 *
 * <p><b>为什么自动恢复只能按时间冷却</b>：工具一旦熔断就不再下发给模型，模型看不到就不会再调用，
 * 也就不会产生新的调用样本；没有新样本，窗口里的成功率不可能自己回升，
 * 所以「等成功率变好再自动恢复」这条路根本走不通。唯一可用的信号是时间：
 * 冷却期满先放回一次，让后续真实调用重新积累样本，再由成功率决定是否再次熔断。
 *
 * <p><b>为什么用指数退避</b>：上游故障可能是短暂的（重启、限流），也可能是长期的（下线、配置错）。
 * 固定 1 小时会让长期故障的上游每轮对话都被探测一次，既浪费请求、也可能持续打扰上游；
 * 1h→2h→4h→8h→16h→24h 的退避让偶发故障快速恢复，而长期故障最多一天探测一次。
 * 手动恢复，或自动恢复后新样本证明健康，都会把计数清零，避免一次历史故障永久抬高退避档位。
 *
 * <p>成功率过低就熔断：该工具不再下发给模型（模型看不到就不会再调），失败率不会继续恶化；
 * 恢复只把统计窗口起点推到当前时刻，不删除历史审计——审计仍然是"服务端替用户跑了什么"的完整留痕。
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
    private static final long HOUR_MS = 60L * 60 * 1000;
    /** 冷却上限 24 小时：长期故障的上游一天最多被探测一次，不再打扰 */
    private static final long MAX_COOLDOWN_MS = 24 * HOUR_MS;
    /** trip_reason 列宽，超长原因要截断，否则写入失败会让熔断静默失效 */
    private static final int REASON_MAX = 200;

    private final AiToolAuditRepo auditRepo;
    private final AiToolStateRepo stateRepo;

    /**
     * 一个外部工具当前的健康度。
     *
     * @param rate 百分比整数（0–100）；calls==0 时为 100，避免"没调用过"被当成"全失败"
     * @param resetAt 最近一次手动/自动恢复的时刻；0 = 从未恢复
     * @param lastAt 窗口内最近一次调用的时刻；0 = 窗口内没调用过
     * @param tripCount 连续熔断次数：每次熔断 +1，手动恢复或确认健康后归零（可 &gt;0 但未熔断：说明退避计数还在观察期）
     * @param trippedAt 当前这次熔断的时刻；未熔断为 0
     * @param autoRestoreAt 预计自动恢复时刻 = trippedAt + 本次冷却时长；未熔断为 0
     * @param autoRestored 本次调用是否刚刚执行了到期自动恢复（用于 App 提示"已自动放回"）
     * @param tripReason 熔断原因；未熔断为空串
     */
    public record ToolHealth(String name, int calls, int ok, int error, int rate,
                             boolean tripped, long resetAt, long lastAt,
                             int tripCount, long trippedAt, long autoRestoreAt,
                             boolean autoRestored, String tripReason) {}

    // ------------------------------------------------------------- 口径

    /** 统计窗口起点 = max(now - 30 天, resetAt, 0)：恢复后只看恢复之后的调用 */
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

    /** 当前累计的连续熔断次数；null（老数据/新建行）按 0 处理 */
    private static int tripCount(AiToolStateEntity state) {
        return state == null || state.getTripCount() == null ? 0 : state.getTripCount();
    }

    /** 对外展示的熔断时刻：未熔断时历史脏数据里的 tripped_at 不返回，避免 UI 误判 */
    private static long trippedAt(AiToolStateEntity state) {
        return tripped(state) ? state.getTrippedAt() : 0L;
    }

    /** 预计自动恢复时刻：只有熔断中才有意义；未熔断固定 0 */
    private static long autoRestoreAt(AiToolStateEntity state) {
        if (!tripped(state)) return 0L;
        return state.getTrippedAt() + cooldownMs(tripCount(state));
    }

    private static String tripReason(AiToolStateEntity state) {
        if (!tripped(state) || state.getTripReason() == null) return "";
        return state.getTripReason();
    }

    /**
     * 第 n 次熔断的冷却时长：1h、2h、4h、8h、16h，24h 封顶。
     *
     * <p>老数据 trip_count=0（V12 迁移前已经熔断的行）也按第 1 次算，
     * 避免出现"冷却 0 毫秒、下一次调用立即放回"的抖动。
     */
    public static long cooldownMs(int tripCount) {
        int n = Math.max(1, tripCount);
        if (n >= 6) return MAX_COOLDOWN_MS;
        return HOUR_MS << (n - 1);
    }

    // ------------------------------------------------------------- 查询

    /**
     * 查询健康度。
     *
     * <p>写操作顺序很重要：先尝试到期自动恢复，再算统计窗口。
     * 自动恢复会把 reset_at 推到 now，窗口起点随之推进；如果先算窗口再恢复，
     * 返回值里 calls/rate 仍然是熔断期间的旧数据，App 会显示"已恢复但成功率还是 0%"。
     */
    public ToolHealth health(Long userId, String toolName) {
        var state = stateRepo.findByUserIdAndToolName(userId, toolName).orElse(null);
        // 本次调用是否刚刚自动恢复，必须在计算窗口之前判定（恢复后 calls 会归 0、rate=100，这是预期）
        boolean autoRestored = autoRestoreIfDue(state);
        long since = since(state);
        // 计数交给 SQL 聚合，不把审计行整批捞回来；lastAt 单独取最近一条
        int calls = (int) auditRepo.countByUserIdAndToolNameAndAtGreaterThanEqual(userId, toolName, since);
        int ok = (int) auditRepo.countByUserIdAndToolNameAndOkAndAtGreaterThanEqual(userId, toolName, 1, since);
        var recent = auditRepo.findByUserIdAndToolNameAndAtGreaterThanEqualOrderByAtDesc(userId, toolName, since);
        long lastAt = recent.isEmpty() ? 0L : recent.get(0).getAt();
        int ratePct = rate(calls, ok);

        // 恢复后新窗口里样本已达标且成功率达标 → 证明工具真的健康，退避计数归零。
        // 不归零的话，一次很久以前的连续故障会让这个工具永远按 24 小时档位冷却。
        if (state != null && !tripped(state) && tripCount(state) > 0
            && calls >= MIN_CALLS && ratePct >= MIN_RATE) {
            state.setTripCount(0);
            stateRepo.save(state);
            log.info("mcp tool backoff reset after healthy window user={} tool={} calls={} rate={}",
                userId, toolName, calls, ratePct);
        }

        return new ToolHealth(toolName, calls, ok, calls - ok, ratePct,
            tripped(state), resetAt(state), lastAt,
            tripCount(state), trippedAt(state), autoRestoreAt(state), autoRestored, tripReason(state));
    }

    /**
     * 是否熔断。已到冷却时刻的工具会在这里先自动恢复（会写库），
     * 所以返回 false 代表工具可以重新下发，不需要用户打开面板。
     */
    public boolean tripped(Long userId, String toolName) {
        var state = stateRepo.findByUserIdAndToolName(userId, toolName).orElse(null);
        autoRestoreIfDue(state);
        return tripped(state);
    }

    private static boolean tripped(AiToolStateEntity state) {
        // reset() 会把 tripped_at 清成 null，这里再判一次先后，历史脏数据（reset 后残留 tripped_at）也不会误熔断
        return state != null && state.getTrippedAt() != null
            && (state.getResetAt() == null || state.getTrippedAt() > state.getResetAt());
    }

    /**
     * 已熔断且已到冷却时刻 → 自动解除熔断。
     *
     * <p>只清 tripped_at/trip_reason，<b>不</b>重置 trip_count：计数代表"最近连续熔断了多少次"，
     * 用来计算下一次冷却时长；只有手动恢复，或恢复后新窗口样本真正达标，才把计数归零。
     *
     * @return true 表示本次调用确实执行了自动恢复（health 用它填 autoRestored）
     */
    private boolean autoRestoreIfDue(AiToolStateEntity state) {
        if (state == null || !tripped(state)) return false;
        long now = System.currentTimeMillis();
        long oldTrippedAt = state.getTrippedAt();
        int count = tripCount(state);
        long dueAt = oldTrippedAt + cooldownMs(count);
        if (now < dueAt) return false;
        state.setTrippedAt(null);
        state.setTripReason("");
        // 与手动恢复一致：统计窗口从恢复时刻重新开始，旧窗口的失败样本不再参与下一次判定
        state.setResetAt(now);
        stateRepo.save(state);
        log.info("mcp tool auto-restored user={} tool={} tripCount={} trippedAt={} dueAt={} lateMs={}",
            state.getUserId(), state.getToolName(), count, oldTrippedAt, dueAt, now - dueAt);
        return true;
    }

    // ------------------------------------------------------------- 熔断 / 恢复

    /** 每次下发工具前调用：够样本且成功率过低就落熔断状态，并返回熔断后的健康度 */
    public ToolHealth evaluateAndTrip(Long userId, String toolName) {
        // health() 内部先做到期自动恢复，再算窗口；这里拿到的已经是恢复后的状态
        var h = health(userId, toolName);
        if (h.tripped() || h.calls() < MIN_CALLS || h.rate() >= MIN_RATE) return h;
        long now = System.currentTimeMillis();
        var state = stateRepo.findByUserIdAndToolName(userId, toolName)
            .orElseGet(() -> AiToolStateEntity.builder().userId(userId).toolName(toolName).build());
        // 每次熔断计数 +1，冷却时长按累计次数指数递增；计数只在手动恢复/确认健康时清零
        int nextCount = tripCount(state) + 1;
        String reason = cut("近 " + WINDOW_DAYS + " 天 " + h.calls() + " 次调用里失败 "
            + h.error() + " 次（成功率 " + h.rate() + "%）");
        state.setTrippedAt(now);
        state.setTripCount(nextCount);
        state.setTripReason(reason);
        // resetAt 保持原值：窗口起点只能由恢复动作推进，不能被熔断动作本身改写
        stateRepo.save(state);
        long cooldown = cooldownMs(nextCount);
        log.info("mcp tool tripped user={} tool={} tripCount={} cooldownMs={} calls={} error={} rate={}",
            userId, toolName, nextCount, cooldown, h.calls(), h.error(), h.rate());
        return new ToolHealth(h.name(), h.calls(), h.ok(), h.error(), h.rate(),
            true, h.resetAt(), h.lastAt(), nextCount, now, now + cooldown, false, reason);
    }

    /** 用户手动恢复：清熔断标记、退避计数归零，并把统计窗口起点推到 now */
    public void reset(Long userId, String toolName) {
        var state = stateRepo.findByUserIdAndToolName(userId, toolName)
            .orElseGet(() -> AiToolStateEntity.builder().userId(userId).toolName(toolName).build());
        state.setTrippedAt(null);
        state.setTripReason("");
        // 手动恢复表示用户已处理完外部问题，退避阶梯从头开始，下次熔断重新按 1 小时冷却
        state.setTripCount(0);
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

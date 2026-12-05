package com.shanji.server.ai;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * v1.25 补：AiUsage token 维度。
 *
 * <p>模型响应里的 {@code usage}（prompt/completion tokens）在 AiService 解析时写入本线程，
 * 由 {@link AiUsageAdvice} 在响应头回传给客户端；流式路径没有响应头可言，
 * 由 AiTaskService 把 token 数写进 done 事件。
 */
public final class AiUsageContext {

    private static final ThreadLocal<long[]> HOLDER = new ThreadLocal<>();

    private AiUsageContext() {}

    public static void from(JsonNode root) {
        if (root == null) return;
        JsonNode u = root.path("usage");
        if (u.isMissingNode() || u.isNull()) return;
        long p = u.path("prompt_tokens").asLong(0);
        long c = u.path("completion_tokens").asLong(0);
        if (p > 0 || c > 0) HOLDER.set(new long[]{p, c});
    }

    public static void set(long prompt, long completion) {
        HOLDER.set(new long[]{prompt, completion});
    }

    public static long[] get() {
        return HOLDER.get();
    }

    public static void clear() {
        HOLDER.remove();
    }
}

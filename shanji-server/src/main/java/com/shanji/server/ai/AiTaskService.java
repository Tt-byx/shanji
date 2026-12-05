package com.shanji.server.ai;

import com.shanji.server.common.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * AI 生成任务中心（后台流式生成 + 断点续传）：
 * - POST /chat/task 创建任务后即在服务端线程池执行，与客户端连接无关（断开不取消）；
 * - GET /chat/stream/{id}?offset=N 以 SSE 输出：先补发 offset 之后的已有内容，再实时推送，
 *   任务完成发 done 事件后关闭连接；
 * - 任务完成后在内存保留 30 分钟，供断线/杀进程后凭 messageId + offset 续传；
 *   任务早已完成时，续传连接直接拿到完整内容。
 * 记录仍存客户端本地 Room（本项目不做多端同步）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiTaskService {

    /** 单个生成任务：缓冲 + 动作行 + 完成态（wait/notify 用任务自身作监视器） */
    public static class StreamTask {
        public final String id;
        public final StringBuilder content = new StringBuilder();

        public StreamTask() { this(UUID.randomUUID().toString().replace("-", "")); }

        /** v1.26：从落盘任务恢复（重启后续传） */
        public StreamTask(String id) { this.id = id; }

        public volatile String act;
        public volatile boolean done;
        /** A-02：终态成功/失败区分（"ok"/"error"），随 done 事件下发；
         *  失败时正文仍是给人看的人话错误，但客户端据此不把它当模型输出喂回上下文 */
        public volatile String status = "ok";
        /** v1.25 补：本次生成消耗的 token（done 事件回传客户端记账） */
        public volatile long promptTokens;
        public volatile long completionTokens;
        public final long createdAt = System.currentTimeMillis();
    }

    /** 完成后保留时长：够杀进程后重新打开 App 续传 */
    private static final long DONE_TTL_MS = 30 * 60_000L;
    /** 兜底：超过该时长仍未完成视为失效（防止 GET 死等） */
    private static final long MAX_LIVE_MS = 5 * 60_000L;

    private final AiService aiService;
    private final AiTaskRepo taskRepo;
    private final Map<String, StreamTask> tasks = new ConcurrentHashMap<>();
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "ai-task");
        t.setDaemon(true);
        return t;
    });

    /** 创建任务并立即返回 messageId（生成在后台执行，不依赖客户端在线） */
    public String start(AiDtos.ChatRequest req, Long userId) {
        if (req.messages() == null || req.messages().isEmpty()) {
            throw new BizException(org.springframework.http.HttpStatus.BAD_REQUEST, "说点什么吧");
        }
        purge();
        StreamTask t = new StreamTask();
        tasks.put(t.id, t);
        // v1.26：任务态先落盘，重启后凭 id + offset 续传
        taskRepo.save(AiTaskEntity.builder()
            .id(t.id).userId(userId).content("").act("").status("ok").done(0)
            .createdAt(t.createdAt).updatedAt(t.createdAt).build());
        pool.submit(() -> run(t, req, userId));
        log.info("ai task started: {}", t.id);
        return t.id;
    }

    public StreamTask get(String id) {
        purge();
        StreamTask mem = tasks.get(id);
        if (mem != null) return mem;
        // v1.26：内存里没有 → 从库里恢复（服务重启/多实例）
        var e = taskRepo.findById(id).orElse(null);
        if (e == null) return null;
        StreamTask t = new StreamTask(e.getId());
        t.content.append(e.getContent() == null ? "" : e.getContent());
        t.act = e.getAct() == null || e.getAct().isBlank() ? null : e.getAct();
        t.status = e.getStatus() == null ? "ok" : e.getStatus();
        if (e.getDone() == 1) {
            t.done = true;
        } else {
            // 生成线程已随重启消失：明确告知中断，不假装还在跑
            if (t.content.length() > 0) t.content.append('\n');
            t.content.append("服务重启，这次生成已中断，请重新发送。");
            t.status = "error";
            t.done = true;
            e.setContent(t.content.toString());
            e.setStatus("error");
            e.setDone(1);
            e.setUpdatedAt(System.currentTimeMillis());
            taskRepo.save(e);
        }
        tasks.put(id, t);
        return t;
    }

    private void run(StreamTask t, AiDtos.ChatRequest req, Long userId) {
        final long[] lastFlush = {0L};
        try {
            aiService.chatStream(
                req, userId,
                delta -> {
                    synchronized (t) {
                        t.content.append(normalize(delta));
                        t.notifyAll();
                        long now = System.currentTimeMillis();
                        if (now - lastFlush[0] > 1000) {   // 每秒最多落一次，避免逐字写库
                            lastFlush[0] = now;
                            flush(t);
                        }
                    }
                },
                act -> { synchronized (t) { t.act = normalize(act); t.notifyAll(); } }
            );
        } catch (Exception e) {
            // 失败也走完任务生命周期：人话错误作为正文补发，客户端照常收到 done（A-02：status=error 区分终态）
            //
            // 注意：流式路径的 429/A-03 **无法**像普通端点那样带 HTTP 状态码或 errorCode ——
            // 响应头早在建立 SSE 时就发出去了，此后只能改事件体。所以限流在这里统一表达为
            // 「正文里一句人话 + 终态 status=error」，客户端按 status 处理（不是漏了 errorCode）。
            String msg = (e instanceof BizException b) ? b.getMsg() : "AI 服务开了小差，稍后再试";
            synchronized (t) {
                if (t.content.length() > 0) t.content.append('\n');
                t.content.append(msg);
                t.status = "error";
                t.notifyAll();
            }
            log.warn("ai task {} failed: {}", t.id, e.toString());
        } finally {
            var usage = AiUsageContext.get();
            if (usage != null) {
                t.promptTokens = usage[0];
                t.completionTokens = usage[1];
                AiUsageContext.clear();
            }
            synchronized (t) { t.done = true; t.notifyAll(); }
            flush(t);
            log.info("ai task {} done, len={}", t.id, t.content.length());
        }
    }

    /** 把当前正文/动作/终态写回落盘任务（幂等 upsert） */
    private void flush(StreamTask t) {
        try {
            var e = taskRepo.findById(t.id).orElse(null);
            if (e == null) return;
            e.setContent(t.content.toString());
            e.setAct(t.act == null ? "" : t.act);
            e.setStatus(t.status);
            e.setDone(t.done ? 1 : 0);
            e.setUpdatedAt(System.currentTimeMillis());
            taskRepo.save(e);
        } catch (Exception ex) {
            log.warn("ai task {} flush failed: {}", t.id, ex.toString());
        }
    }

    /** SSE 按行输出，\r 会让客户端 readLine 断行：统一归一成 \n */
    private static String normalize(String s) {
        return s.replace("\r\n", "\n").replace('\r', '\n');
    }

    private void purge() {
        long now = System.currentTimeMillis();
        // v1.26：落盘任务保留 7 天（够用户回看/续传，又不会无限膨胀）
        try {
            taskRepo.deleteByCreatedAtLessThan(now - 7L * 24 * 3600_000L);
        } catch (Exception ignore) {
            // 清理失败不影响主流程
        }
        Iterator<Map.Entry<String, StreamTask>> it = tasks.entrySet().iterator();
        while (it.hasNext()) {
            StreamTask t = it.next().getValue();
            long age = now - t.createdAt;
            if (t.done ? age > DONE_TTL_MS : age > MAX_LIVE_MS) it.remove();
        }
    }
}

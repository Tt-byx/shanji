package com.shanji.server.ai;

import com.shanji.server.common.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import org.springframework.http.HttpStatus;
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

        private final Long userId;
        final long createdAt;

        StreamTask(String id, Long userId, long createdAt) {
            this.id = id;
            this.userId = userId;
            this.createdAt = createdAt;
        }

        boolean visibleTo(Long reader, long now) {
            return !cancelled && Objects.equals(userId, reader) && now - createdAt <= RETENTION_MS;
        }

        public volatile String act;
        public volatile boolean done;
        private volatile boolean cancelled;
        /** A-02：终态成功/失败区分（"ok"/"error"），随 done 事件下发；
         *  失败时正文仍是给人看的人话错误，但客户端据此不把它当模型输出喂回上下文 */
        public volatile String status = "ok";
        /** v1.25 补：本次生成消耗的 token（done 事件回传客户端记账） */
        public volatile long promptTokens;
        public volatile long completionTokens;
    }

    /** 完成后保留时长：够杀进程后重新打开 App 续传 */
    private static final long DONE_TTL_MS = 30 * 60_000L;
    /** 兜底：超过该时长仍未完成视为失效（防止 GET 死等） */
    private static final long MAX_LIVE_MS = 5 * 60_000L;

    private static final long RETENTION_MS = 7L * 24 * 3_600_000L;
    // Refuse excess requests before creating database rows or background jobs.
    private final Semaphore slots = new Semaphore(2);
    private final java.util.concurrent.atomic.AtomicLong nextCleanup = new java.util.concurrent.atomic.AtomicLong();
    private final AiService aiService;
    private final AiTaskRepo taskRepo;
    private final Map<String, StreamTask> tasks = new ConcurrentHashMap<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "ai-task");
        t.setDaemon(true);
        return t;
    });

    /** 创建任务并立即返回 messageId（生成在后台执行，不依赖客户端在线） */
    public String start(AiDtos.ChatRequest req, Long userId, Runnable refund) {
        if (req.messages() == null || req.messages().isEmpty()) {
            throw new BizException(org.springframework.http.HttpStatus.BAD_REQUEST, "说点什么吧");
        }
        if (!slots.tryAcquire()) throw new BizException(HttpStatus.TOO_MANY_REQUESTS, "AI 忙不过来，稍后再试");
        StreamTask t = new StreamTask(UUID.randomUUID().toString().replace("-", ""), userId, System.currentTimeMillis());
        try {
            purge();
            taskRepo.save(AiTaskEntity.builder()
                .id(t.id).userId(userId).content("").act("").status("ok").done(0)
                .createdAt(t.createdAt).updatedAt(t.createdAt).build());
            tasks.put(t.id, t);
            pool.execute(() -> {
                try { run(t, req, userId); }
                finally {
                    slots.release();
                    if (!t.done || !"ok".equals(t.status)) refund.run();
                }
            });
            return t.id;
        } catch (RuntimeException e) {
            tasks.remove(t.id);
            slots.release();
            throw e;
        }
    }

    /** Account deletion clears cached data and wakes already connected readers. */
    public void forget(long userId) {
        for (StreamTask task : tasks.values()) {
            if (!Objects.equals(task.userId, userId)) continue;
            synchronized (task) {
                task.cancelled = true;
                task.status = "error";
                task.content.setLength(0);
                task.act = null;
                task.done = true;
                task.notifyAll();
            }
            tasks.remove(task.id, task);
        }
    }

    public StreamTask get(String id, Long reader) {
        if (id == null || !id.matches("[a-f0-9]{32}")) return null;
        purge();
        long now = System.currentTimeMillis();
        StreamTask mem = tasks.get(id);
        if (mem != null) return mem.visibleTo(reader, now) ? mem : null;
        // Check the owner before returning content or marking an interrupted task.
        var e = taskRepo.findByIdAndUserIdAndCreatedAtGreaterThanEqual(id, reader, now - RETENTION_MS).orElse(null);
        if (e == null) return null;
        StreamTask t = new StreamTask(e.getId(), e.getUserId(), e.getCreatedAt());
        if (!t.visibleTo(reader, now)) return null;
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
        // A restored result is already complete. Do not keep old content resident again.
        return t;
    }

    private void run(StreamTask t, AiDtos.ChatRequest req, Long userId) {
        final long[] lastFlush = {0L};
        try {
            if (t.cancelled) return;
            aiService.chatStream(
                req, userId,
                delta -> {
                    synchronized (t) {
                        if (t.cancelled) throw new java.util.concurrent.CancellationException();
                        t.content.append(normalize(delta));
                        t.notifyAll();
                        long now = System.currentTimeMillis();
                        if (now - lastFlush[0] > 1000) {   // 每秒最多落一次，避免逐字写库
                            lastFlush[0] = now;
                            flush(t);
                        }
                    }
                },
                act -> { synchronized (t) {
                    if (t.cancelled) throw new java.util.concurrent.CancellationException();
                    t.act = normalize(act);
                    t.notifyAll();
                } }
            );
        } catch (Exception e) {
            // 失败也走完任务生命周期：人话错误作为正文补发，客户端照常收到 done（A-02：status=error 区分终态）
            //
            // 注意：流式路径的 429/A-03 **无法**像普通端点那样带 HTTP 状态码或 errorCode ——
            // 响应头早在建立 SSE 时就发出去了，此后只能改事件体。所以限流在这里统一表达为
            // 「正文里一句人话 + 终态 status=error」，客户端按 status 处理（不是漏了 errorCode）。
            if (t.cancelled) return;
            String msg = (e instanceof BizException b) ? b.getMsg() : "AI 服务开了小差，稍后再试";
            synchronized (t) {
                if (t.content.length() > 0) t.content.append('\n');
                t.content.append(msg);
                t.status = "error";
                t.notifyAll();
            }
            log.warn("AI task failed: {}", e.getClass().getSimpleName());
        } finally {
            var usage = AiUsageContext.get();
            if (usage != null) {
                t.promptTokens = usage[0];
                t.completionTokens = usage[1];
                AiUsageContext.clear();
            }
            synchronized (t) {
                if (t.content.isEmpty() && (t.act == null || t.act.isBlank())) t.status = "error";
                t.done = true;
                t.notifyAll();
            }
            flush(t);
            log.debug("AI task finished");
        }
    }

    /** 把当前正文/动作/终态写回落盘任务（幂等 upsert） */
    private void flush(StreamTask t) {
        if (t.cancelled) return;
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
            log.warn("AI task flush failed: {}", ex.getClass().getSimpleName());
        }
    }

    /** SSE 按行输出，\r 会让客户端 readLine 断行：统一归一成 \n */
    private static String normalize(String s) {
        return s.replace("\r\n", "\n").replace('\r', '\n');
    }

    private void purge() {
        long now = System.currentTimeMillis();
        // Preserve the existing seven-day cache expiry, but avoid a delete query on each read.
        long next = nextCleanup.get();
        if (now >= next && nextCleanup.compareAndSet(next, now + 3600_000L)) {
            try {
                taskRepo.deleteByCreatedAtLessThan(now - RETENTION_MS);
            } catch (RuntimeException e) {
                log.warn("AI task cleanup failed: {}", e.getClass().getSimpleName());
            }
        }
        Iterator<Map.Entry<String, StreamTask>> it = tasks.entrySet().iterator();
        while (it.hasNext()) {
            StreamTask t = it.next().getValue();
            long age = now - t.createdAt;
            if (t.done ? age > DONE_TTL_MS : age > MAX_LIVE_MS) it.remove();
        }
    }
}

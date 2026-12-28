package com.shanji.server.ai;

import com.shanji.server.common.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

@Service
@Profile("public")
@RequiredArgsConstructor
public class PublicQuota {
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;
    @Value("${shanji.ai.daily-limit}") private int dailyLimit;
    @Value("${shanji.ai.model}") private String model;

    public record Status(int limit, int used, int remaining, long resetAt, String model) {}
    record Day(long start, long end) {}
    static Day day(long now) {
        var d = Instant.ofEpochMilli(now).atZone(ZONE).toLocalDate();
        return new Day(d.atStartOfDay(ZONE).toInstant().toEpochMilli(),
            d.plusDays(1).atStartOfDay(ZONE).toInstant().toEpochMilli());
    }

    static String requestKey(String input) {
        if (input == null) return UUID.randomUUID().toString();
        try {
            String uuid = UUID.fromString(input).toString();
            if (uuid.equalsIgnoreCase(input)) return uuid;
        } catch (IllegalArgumentException ignored) { }
        throw new BizException(HttpStatus.BAD_REQUEST, "请求标识格式不正确");
    }

    public static final class Exhausted extends BizException {
        Exhausted() { super(HttpStatus.TOO_MANY_REQUESTS, "今日 AI 次数已用完，北京时间零点恢复"); }
    }

    private void lockOwner(long id) {
        if (db.queryForList("SELECT id FROM `user` WHERE id=? FOR UPDATE", Long.class, id).isEmpty()) {
            throw new BizException(HttpStatus.UNAUTHORIZED, "请重新登录");
        }
    }

    public Status status(long userId) {
        return status(userId, day(System.currentTimeMillis()));
    }

    private Status status(long userId, Day period) {
        int used = db.queryForObject("""
            SELECT COUNT(*) FROM ai_quota_call WHERE user_id=? AND reserved_at>=? AND reserved_at<?
            """, Integer.class, userId, period.start(), period.end());
        return new Status(dailyLimit, used, Math.max(0, dailyLimit - used), period.end(), model);
    }

    /** Serialize short reservations across JVMs. Never hold the lock during model I/O. */
    @Transactional
    public long reserve(long userId, String keyHeader) {
        String key = requestKey(keyHeader);
        lockOwner(userId);
        long now = System.currentTimeMillis();
        if (db.queryForObject("SELECT COUNT(*) FROM ai_quota_call WHERE user_id=? AND request_key=?",
            Integer.class, userId, key) != 0) {
            throw new BizException(HttpStatus.CONFLICT, "这一请求已处理或正在生成，请勿重复提交");
        }
        if (status(userId, day(now)).remaining() == 0) throw new Exhausted();
        db.update("INSERT INTO ai_quota_call (user_id, request_key, reserved_at) VALUES (?, ?, ?)", userId, key, now);
        return db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    /** Match the reservation ID, so late or repeated refunds cannot cancel a later retry. */
    public void refund(long userId, long id) {
        db.update("DELETE FROM ai_quota_call WHERE user_id=? AND id=?", userId, id);
    }

    @Transactional
    public String feedback(long userId, String message) {
        lockOwner(userId);
        long now = System.currentTimeMillis();
        var today = day(now);
        int recent = db.queryForObject("""
            SELECT COUNT(*) FROM ai_feedback WHERE user_id=? AND created_at>=? AND created_at<?
            """, Integer.class, userId, today.start(), today.end());
        if (recent >= 5) throw new BizException(HttpStatus.TOO_MANY_REQUESTS, "今日已提交五条反馈，请稍后再试");
        String ticket = UUID.randomUUID().toString();
        db.update("INSERT INTO ai_feedback(ticket, user_id, message, created_at) VALUES (?, ?, ?, ?)",
            ticket, userId, message.strip(), now);
        return ticket;
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 30_000)
    public void expire() {
        long now = System.currentTimeMillis();
        db.update("DELETE FROM ai_quota_call WHERE reserved_at<?", now - 2L * 86_400_000L);
        db.update("DELETE FROM ai_feedback WHERE created_at<?", now - 30L * 86_400_000L);
        db.update("DELETE FROM ai_task WHERE created_at<?", now - 7L * 86_400_000L);
        db.update("DELETE FROM ai_tool_audit WHERE at<?", now - 7L * 86_400_000L);
    }
}

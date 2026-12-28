package com.shanji.server.auth;

import com.shanji.server.common.BizException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.concurrent.TimeUnit;

/** Bound expensive login and registration work per source, including simultaneous requests. */
final class AuthRateLimit {
    private final LinkedHashMap<String, ArrayDeque<Long>> recent = new LinkedHashMap<>(256, .75f, true);

    void check(HttpServletRequest req, boolean registration) {
        String ip = source(req.getRemoteAddr(), req.getHeader("X-Real-IP"));
        if (!allow(ip, registration, TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))) {
            throw new BizException(HttpStatus.TOO_MANY_REQUESTS,
                registration ? "注册过于频繁，请稍后再试" : "登录过于频繁，请一分钟后再试");
        }
    }

    // Only a local reverse proxy that overwrites this header may speak for a remote client.
    static String source(String peer, String forwarded) {
        if (("127.0.0.1".equals(peer) || "::1".equals(peer) || "0:0:0:0:0:0:0:1".equals(peer)) &&
            forwarded != null && forwarded.matches("[0-9a-fA-F:.]{2,45}")) return forwarded;
        return peer;
    }

    synchronized boolean allow(String ip, boolean registration, long now) {
        String key = (registration ? "r:" : "l:") + ip;
        var calls = recent.computeIfAbsent(key, unused -> new ArrayDeque<>());
        if (recent.size() > 4096) recent.pollFirstEntry();
        long interval = registration ? 600_000L : 60_000L;
        while (!calls.isEmpty() && now - calls.getFirst() >= interval) calls.removeFirst();
        if (calls.size() >= (registration ? 8 : 12)) return false;
        calls.addLast(now);
        return true;
    }
}

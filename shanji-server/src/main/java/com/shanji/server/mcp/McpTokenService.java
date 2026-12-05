package com.shanji.server.mcp;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * v1.27 MCP 凭证服务：生成 / 列出 / 吊销 / 校验。
 *
 * <p>token 明文形如 {@code sjm_<32 hex>}，只在生成时返回一次；库里存 SHA-256 十六进制。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpTokenService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final McpTokenRepo repo;

    public record Created(String token, McpTokenEntity meta) {}

    public static String sha256(String s) {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @Transactional
    public Created create(Long userId, String label) {
        byte[] buf = new byte[16];
        RANDOM.nextBytes(buf);
        String token = "sjm_" + HexFormat.of().formatHex(buf);
        long now = System.currentTimeMillis();
        var e = McpTokenEntity.builder()
            .tokenHash(sha256(token))
            .userId(userId)
            .label(label == null ? "" : label.trim())
            .createdAt(now)
            .lastUsedAt(0)
            .revoked(0)
            .build();
        repo.save(e);
        // 明文只在这里返回一次
        return new Created(token, e);
    }

    @Transactional
    public Optional<Long> resolve(String token) {
        if (token == null || !token.startsWith("sjm_")) return Optional.empty();
        var e = repo.findByTokenHashAndRevoked(sha256(token), 0).orElse(null);
        if (e == null) return Optional.empty();
        // 节流：一分钟内只落一次 lastUsedAt，避免每个请求都写库
        long now = System.currentTimeMillis();
        if (now - e.getLastUsedAt() > 60_000L) {
            e.setLastUsedAt(now);
            repo.save(e);
        }
        return Optional.of(e.getUserId());
    }

    public List<McpTokenEntity> list(Long userId) {
        return repo.findByUserIdOrderByCreatedAtDesc(userId);
    }

    /** 用 tokenHash 前 12 位作为对外 id（不泄露完整哈希） */
    public static String publicId(McpTokenEntity e) {
        return e.getTokenHash().substring(0, 12);
    }

    @Transactional
    public boolean revoke(Long userId, String publicId) {
        for (var e : repo.findByUserIdOrderByCreatedAtDesc(userId)) {
            if (publicId(e).equals(publicId)) {
                e.setRevoked(1);
                repo.save(e);
                return true;
            }
        }
        return false;
    }
}

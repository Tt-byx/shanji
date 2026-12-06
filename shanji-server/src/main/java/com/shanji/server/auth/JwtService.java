package com.shanji.server.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class JwtService {

    @Value("${shanji.jwt.secret}")
    private String secret;

    @Value("${shanji.jwt.expire-days}")
    private long expireDays;

    /**
     * v1.30 D8：密钥体检。
     *
     * 仓库里曾经有明文默认值；一旦生产用默认密钥起服务，任何人拿到仓库就能伪造任意用户 token，
     * 再顺着 MCP token 读写别人账本。这里在启动时就把话说清楚（不直接崩，是为了本地开发还能跑）。
     */
    @jakarta.annotation.PostConstruct
    void guardSecret() {
        int len = secret == null ? 0 : secret.length();
        boolean weak = len < 32
            || secret.contains("change-me") || secret.contains("CHANGE_ME")
            || secret.contains("shanji-dev-secret");
        if (weak) {
            log.error("==========================================================");
            log.error("JWT 密钥过弱（长度 {}）：生产环境请用 32 字节以上随机串", len);
            log.error("生成：openssl rand -hex 32  → 写入环境变量 JWT_SECRET");
            log.error("当前密钥可被猜中，任何人可伪造他人登录态与 MCP token");
            log.error("==========================================================");
        }
    }

    private SecretKey key() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    /** 签发 token */
    public String issue(String username) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
            .subject(username)
            .issuedAt(new Date(now))
            .expiration(new Date(now + expireDays * 24 * 3600_000L))
            .signWith(key())
            .compact();
    }

    /** 校验并解析用户名，非法/过期返回 null */
    public String parse(String token) {
        try {
            Claims claims = Jwts.parser().verifyWith(key()).build()
                .parseSignedClaims(token).getPayload();
            return claims.getSubject();
        } catch (Exception e) {
            return null;
        }
    }

    public long expireAt() {
        return System.currentTimeMillis() + expireDays * 24 * 3600_000L;
    }
}

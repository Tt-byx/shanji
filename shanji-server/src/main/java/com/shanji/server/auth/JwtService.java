package com.shanji.server.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Objects;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class JwtService {

    @Value("${shanji.jwt.secret}")
    private String secret;

    /**
     * v1.30 D8：密钥版本号（写进 JWT header 的 kid）。
     *
     * 为什么需要它：换密钥时老 token 用旧密钥签名，本来就会被签名校验挡住；
     * 但"同一份弱密钥曾被公开泄露"这种情况，光换密钥还不够——要能让旧 token 立刻失效。
     * kid 写进 header 后，解析时对不上当前版本就返回 null，等于一秒钟完成全量吊销。
     */
    @Value("${shanji.jwt.kid:v1}")
    private String kid;

    @Value("${shanji.jwt.expire-days}")
    private long expireDays;

    /**
     * v1.30 D8 收尾：密钥体检从「只打日志」升级为「直接拒绝启动」。
     *
     * 原来的实现只在日志里喊两声，可服务照常起来——运维没看到日志，生产就带着一个人人可猜的
     * 密钥跑，任何人拿到仓库就能伪造任意用户 token，再顺着 MCP token 读写别人账本。
     * 这种风险不能靠"记得看日志"来规避，只能让启动失败。
     *
     * 判定标准：长度 < 32 字节（HS256 至少要 256 bit），或历史上出现过的明文默认值片段。
     * 注意：application.yml 里已删掉默认值，没配 JWT_SECRET 时 Spring 在解析占位符阶段就会失败，
     * 这里主要兜住"配了个弱值"的情况（例如误把旧默认值塞进 /etc/shanji/env）。
     */
    @jakarta.annotation.PostConstruct
    void guardSecret() {
        int len = secret == null ? 0 : secret.length();
        boolean weak = len < 32
            || secret.contains("change-me") || secret.contains("CHANGE_ME")
            || secret.contains("shanji-dev-secret");
        if (weak) {
            // 只报长度和原因，绝不把密钥本身打进日志（日志也可能被人看到）
            throw new IllegalStateException(
                "JWT 密钥不合格（长度 " + len + " 字节）：启动已中止。"
                    + "要求 32 字节以上随机串，且不含 change-me/CHANGE_ME/shanji-dev-secret 等占位值；"
                    + "生成方式：openssl rand -hex 32 → 写入环境变量 JWT_SECRET（/etc/shanji/env）。");
        }
        if (kid == null || kid.isBlank()) {
            // kid 为空会让 header().keyId("") 直接抛异常，不如在这里把配置问题说清楚
            throw new IllegalStateException("JWT_KID 不能为空：请保留默认值 v1 或显式配置；换密钥时同步升级版本号。");
        }
        log.info("JWT 密钥体检通过：长度 {} 字节，kid={}", len, kid);
    }

    private SecretKey key() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    /** 签发 token：header.kid 标注密钥版本，供 parse 侧做"旧 token 立即失效" */
    public String issue(String username, long userId) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
            // jjwt 0.12.x：header().keyId(...) 返回 BuilderHeader，.and() 回到 JwtBuilder
            .header().keyId(kid).and()
            .subject(username)
            .claim("uid", userId)
            .issuedAt(new Date(now))
            .expiration(new Date(now + expireDays * 24 * 3600_000L))
            .signWith(key())
            .compact();
    }

    public record Identity(String username, Long userId) {}

    /** Legacy personal deployments issued username-only JWTs. Public deployments never accept them. */
    public Identity parse(String token) {
        try {
            Jws<Claims> jws = Jwts.parser().verifyWith(key()).build()
                .parseSignedClaims(token);
            // v1.30 D8：签名有效还不够，还要确认签发时的密钥版本就是当前版本。
            // 老 token（没有 kid，或 kid 是旧版本）一律当无效：这样 JWT_SECRET+JWT_KID 一起换，
            // 泄露场景下所有旧登录态立刻作废，不用等 30 天过期。
            String tokenKid = jws.getHeader().getKeyId();
            if (!Objects.equals(kid, tokenKid)) {
                log.debug("token 的 kid({}) 与当前版本({}) 不一致，按无效处理", tokenKid, kid);
                return null;
            }
            var claims = jws.getPayload();
            if (claims.getSubject() == null || claims.getExpiration() == null) return null;
            return new Identity(claims.getSubject(), claims.get("uid", Long.class));
        } catch (Exception e) {
            return null;
        }
    }

    public long expireAt() {
        return System.currentTimeMillis() + expireDays * 24 * 3600_000L;
    }
}
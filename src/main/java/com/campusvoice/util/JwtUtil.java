package com.campusvoice.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

/** JWT 签发与解析：学生匿名 token / 管理员 token 两套，用 claim.type 区分 */
@Component
public class JwtUtil {
    public static final String TYPE_STUDENT = "STUDENT";
    public static final String TYPE_ADMIN = "ADMIN";

    @Value("${jwt.secret}") private String secret;
    @Value("${jwt.student-ttl-days:30}") private long studentTtlDays;
    @Value("${jwt.admin-ttl-hours:12}") private long adminTtlHours;
    @Value("${jwt.refresh-ttl-days:7}") private long refreshTtlDays;

    /** 启动时强制校验签名密钥强度：HS256 至少 32 字节，拒绝空值/弱密钥（防止离线伪造 token） */
    @PostConstruct
    void validateSecret() {
        if (secret == null || secret.isBlank() || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("jwt.secret（JWT_SECRET）必须配置且 UTF-8 长度不少于 32 字节");
        }
    }

    private SecretKey key() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    /** 签发 token；type=STUDENT/ADMIN, subject 存用户ID（无 sid，兼容旧调用） */
    public String sign(Long userId, String type, String username) {
        return sign(userId, type, username, null);
    }

    /**
     * 签发 token 并绑定会话 sid：拦截器据此实时校验会话未被登出/吊销，
     * 使退出登录、封禁等操作对 access token 立即生效。
     */
    public String sign(Long userId, String type, String username, String sessionId) {
        long ttlMs = TYPE_STUDENT.equals(type)
                ? studentTtlDays * 86400000L
                : adminTtlHours * 3600000L;
        Map<String, Object> claims = new HashMap<>();
        claims.put("type", type);
        if (username != null) claims.put("username", username);
        if (sessionId != null && !sessionId.isBlank()) claims.put("sid", sessionId);
        return Jwts.builder()
                .claims(claims)
                .subject(String.valueOf(userId))
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + ttlMs))
                .signWith(key())
                .compact();
    }

    /** 签发 refresh token（有效期更长，claim.type=REFRESH），ver 用于轮转吊销旧 token（旧版共享用户版本号） */
    public String signRefresh(Long userId, String realType, int tokenVersion) {
        return signRefresh(userId, realType, tokenVersion, null);
    }

    /**
     * 签发会话级 refresh token：sid 标识一次登录会话，ver 为该会话独立的轮转版本。
     * 同一账号多设备/多标签页各自持有不同 sid，互不踢下线；同一 sid 的旧 refresh 仍立即失效。
     */
    public String signRefresh(Long userId, String realType, int tokenVersion, String sessionId) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("type", "REFRESH");
        claims.put("realType", realType);
        claims.put("ver", tokenVersion);
        if (sessionId != null && !sessionId.isBlank()) claims.put("sid", sessionId);
        return Jwts.builder()
                .claims(claims)
                .subject(String.valueOf(userId))
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + refreshTtlDays * 86400000L))
                .signWith(key())
                .compact();
    }

    /** 兼容旧调用：版本号视为 0 */
    public String signRefresh(Long userId, String realType) {
        return signRefresh(userId, realType, 0);
    }

    /** refresh token 有效期（天），用于创建会话过期时间 */
    public long refreshTtlDays() {
        return refreshTtlDays;
    }

    /** 解析并校验签名/过期，失败抛异常由拦截器转为 401 */
    public Claims parse(String token) {
        return Jwts.parser()
                .verifyWith(key())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public Long userId(Claims c) { return Long.valueOf(c.getSubject()); }
    public String type(Claims c) { return c.get("type", String.class); }

    /** 读取 refresh token 的轮转版本号，缺失视为 0 */
    public int tokenVersion(Claims c) {
        Number n = c.get("ver", Number.class);
        return n == null ? 0 : n.intValue();
    }

    /** 读取会话 ID（旧版 token 无此 claim，返回 null） */
    public String sessionId(Claims c) {
        return c.get("sid", String.class);
    }
}

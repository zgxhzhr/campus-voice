package com.campusvoice.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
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

    private SecretKey key() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    /** 签发 token；type=STUDENT/ADMIN, subject 存用户ID */
    public String sign(Long userId, String type, String username) {
        long ttlMs = TYPE_STUDENT.equals(type)
                ? studentTtlDays * 86400000L
                : adminTtlHours * 3600000L;
        Map<String, Object> claims = new HashMap<>();
        claims.put("type", type);
        if (username != null) claims.put("username", username);
        return Jwts.builder()
                .claims(claims)
                .subject(String.valueOf(userId))
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + ttlMs))
                .signWith(key())
                .compact();
    }

    /** 签发 refresh token（有效期更长，claim.type=REFRESH），ver 用于轮转吊销旧 token */
    public String signRefresh(Long userId, String realType, int tokenVersion) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("type", "REFRESH");
        claims.put("realType", realType);
        claims.put("ver", tokenVersion);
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
}

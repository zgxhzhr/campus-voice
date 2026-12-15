package com.campusvoice.service;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * 不可逆脱敏服务：SHA-256 + per-user salt + 应用级 pepper。
 * 依据：04_DDD §3.2。所有"存了不想还原"的字段（学号/昵称/邮箱查重）统一走这里，
 * 禁止业务代码手写哈希。
 */
@Service
public class MaskingService {

    /** pepper 必须由环境变量 MASKING_PEPPER 注入，不提供开发默认值 */
    @Value("${masking.pepper}")
    private String pepper;

    /** 启动时校验 pepper 非空且具备最小长度，防止弱配置/空配置静默生效 */
    @PostConstruct
    void validatePepper() {
        if (pepper == null || pepper.isBlank() || pepper.length() < 16) {
            throw new IllegalStateException("masking.pepper（MASKING_PEPPER）必须配置且长度不少于 16 个字符");
        }
    }

    /** 生成 per-user 随机盐：32 字节 = 64 hex */
    public String generatePerUserSalt() {
        byte[] salt = new byte[32];
        new SecureRandom().nextBytes(salt);
        return HexFormat.of().formatHex(salt);
    }

    /** 不可逆哈希：SHA-256(pepper + ":" + raw + ":" + perUserSalt) */
    public String hash(String raw, String perUserSalt) {
        if (raw == null || raw.isBlank()) return raw;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String compound = pepper + ":" + raw + ":" + (perUserSalt == null ? "" : perUserSalt);
            md.update(compound.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /** 无盐哈希（用于 email_hash 查重场景，hash(email) 全局一致） */
    public String hashUnsalted(String raw) {
        return hash(raw, "");
    }

    /**
     * 验证码专用 HMAC-SHA256(pepper, code)：无 pepper 无法离线穷举 6 位数字，
     * 避免无盐 SHA-256 可被直接暴力还原。
     */
    public String hmacCode(String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(pepper.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(code.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("验证码 HMAC 计算失败", e);
        }
    }

    /** 常量时间比较两个十六进制哈希，避免时序侧信道 */
    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    /** 判断值是否已是哈希（32 位 MD5 / 64 位 SHA-256），防二次哈希 */
    public boolean isAlreadyHashed(String value) {
        return value != null && (value.matches("^[0-9a-f]{32}$") || value.matches("^[0-9a-f]{64}$"));
    }

    public String hashStudentId(String studentId, String salt) { return hash("sid:" + studentId, salt); }
    public String hashNickname(String nickname, String salt) { return hash("nick:" + nickname, salt); }
}

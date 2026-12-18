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
import java.util.Locale;
import java.text.Normalizer;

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

    // ============================================================
    // 匿名标识绑定（v1.2 拆分）：
    // 1) 全局 pepper 的 HMAC-SHA256：学号/姓名/手机归一化后判重绑定，全局一致且不可逆；
    // 2) per-user salt 的 SHA-256：仅用于脱敏展示（不参与判重）。
    // ============================================================

    /** 全局 pepper 的 HMAC-SHA256：同一 kind + 归一化值全局一致，用于学号/姓名/手机判重绑定 */
    public String hmacIdentity(String kind, String normalizedValue) {
        if (normalizedValue == null) return null;
        return hmacSha256((kind == null ? "" : kind) + ":" + normalizedValue, pepper);
    }

    /** per-user salt 的 SHA-256：仅用于脱敏展示，不参与判重（不存明文） */
    public String hashForDisplay(String kind, String normalizedValue, String perUserSalt) {
        return hash((kind == null ? "" : kind) + ":" + normalizedValue, perUserSalt);
    }

    /** 归一化邮箱：NFKC、去首尾空白、转小写（防止大小写变体绕过冷却/频控或重复建号） */
    public static String normalizeEmail(String raw) {
        if (raw == null) return null;
        return Normalizer.normalize(raw, Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT);
    }

    /** 输入是否更像手机号（数字/空格/+/-/括号），用于区分手机号与邮箱登录标识 */
    public static boolean looksLikePhone(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        return !s.isEmpty() && s.matches("^\\+?[0-9\\s\\-()]{5,20}$");
    }

    /** 归一化学号：NFKC、去空白、转大写 */
    public static String normalizeStudentNo(String raw) {
        if (raw == null) return null;
        return Normalizer.normalize(raw, Normalizer.Form.NFKC).trim()
                .replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    /** 归一化姓名：NFKC、去空白、拉丁字母转小写（中文不受影响） */
    public static String normalizeName(String raw) {
        if (raw == null) return null;
        return Normalizer.normalize(raw, Normalizer.Form.NFKC).trim()
                .replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    /** 归一化手机号：NFKC、去空白/连字符/括号、去 +86/86 前缀 */
    public static String normalizePhone(String raw) {
        if (raw == null) return null;
        String s = Normalizer.normalize(raw, Normalizer.Form.NFKC).trim()
                .replaceAll("[\\s\\-()]", "");
        if (s.startsWith("+86")) s = s.substring(3);
        else if (s.startsWith("86") && s.length() == 13) s = s.substring(2);
        return s;
    }

    private static String hmacSha256(String message, String key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 计算失败", e);
        }
    }
}

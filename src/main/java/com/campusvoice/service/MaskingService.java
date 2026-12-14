package com.campusvoice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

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

    @Value("${masking.pepper:campus-voice-pepper-2026}")
    private String pepper;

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

    /** 判断值是否已是哈希（32 位 MD5 / 64 位 SHA-256），防二次哈希 */
    public boolean isAlreadyHashed(String value) {
        return value != null && (value.matches("^[0-9a-f]{32}$") || value.matches("^[0-9a-f]{64}$"));
    }

    public String hashStudentId(String studentId, String salt) { return hash("sid:" + studentId, salt); }
    public String hashNickname(String nickname, String salt) { return hash("nick:" + nickname, salt); }
}

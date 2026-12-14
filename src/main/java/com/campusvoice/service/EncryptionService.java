package com.campusvoice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 可逆加密服务：AES-256-GCM，仅用于邮箱（发通知时需解密）。
 * 依据：04_DDD §3.3。IV 每次随机，GCM 自带完整性校验。
 */
@Service
public class EncryptionService {

    private static final int GCM_IV_LENGTH = 12;
    private static final int TAG_LENGTH = 128;
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    private final SecretKey masterKey;

    public EncryptionService(@Value("${encryption.master-key}") String masterKeyBase64) {
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(masterKeyBase64);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("encryption.master-key 不是合法 Base64", e);
        }
        if (keyBytes.length != 32) {
            throw new IllegalStateException("AES-256 密钥必须是 32 字节（Base64 解码后），当前=" + keyBytes.length);
        }
        this.masterKey = new SecretKeySpec(keyBytes, "AES");
    }

    /** 加密返回 [Base64密文, Base64 IV] */
    public String[] encrypt(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) return new String[]{null, null};
        try {
            byte[] iv = new byte[GCM_IV_LENGTH];
            new SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, masterKey, new GCMParameterSpec(TAG_LENGTH, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return new String[]{
                    Base64.getEncoder().encodeToString(encrypted),
                    Base64.getEncoder().encodeToString(iv)
            };
        } catch (Exception e) {
            throw new IllegalStateException("AES-GCM 加密失败", e);
        }
    }

    /** 解密（发邮件时还原邮箱） */
    public String decrypt(String cipherBase64, String ivBase64) {
        if (cipherBase64 == null || cipherBase64.isBlank()) return null;
        try {
            byte[] encrypted = Base64.getDecoder().decode(cipherBase64);
            byte[] iv = Base64.getDecoder().decode(ivBase64);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, masterKey, new GCMParameterSpec(TAG_LENGTH, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new SecurityException("邮箱密文校验失败，可能被篡改或密钥不匹配", e);
        }
    }
}

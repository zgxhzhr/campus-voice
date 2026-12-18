package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 学生登录凭证（v1.3）：
 * - phone_hash：HMAC-SHA256(pepper, 归一化手机号)，手机号登录查找与全局唯一；
 * - phone_cipher / phone_iv：AES-256-GCM 加密手机号，仅用于本人账号页脱敏展示；
 * - password_hash：BCrypt 登录密码哈希（可为空；验证码登录后可在账号页设置）。
 */
@Data
@TableName("student_auth_credential")
public class StudentAuthCredential {
    @TableId(type = IdType.AUTO) private Long id;
    private Long studentUserId;
    private String phoneHash;
    private String phoneCipher;
    private String phoneIv;
    private String passwordHash;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

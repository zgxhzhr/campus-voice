package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 学生身份绑定（学号/姓名/手机）：
 * - *_hmac：全局 pepper 的 HMAC-SHA256（归一化后），用于判重绑定（学号/手机全局唯一）；
 * - *_display_hash：per-user salt 的 SHA-256，仅用于脱敏展示，不参与判重。
 * 不落任何明文 PII。
 */
@Data
@TableName("student_identity")
public class StudentIdentity {
    @TableId(type = IdType.AUTO) private Long id;
    private Long studentUserId;
    private String studentNoHmac;
    private String nameHmac;
    private String phoneHmac;
    private String studentNoDisplayHash;
    private String nameDisplayHash;
    private String phoneDisplayHash;
    private String boundIp;
    private String boundDevice;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

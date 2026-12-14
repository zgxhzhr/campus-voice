package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/** 学生用户（脱敏 v2：哈希不可逆 + 邮箱 AES 可逆） */
@Data
@TableName("student_user")
public class StudentUser {
    @TableId(type = IdType.AUTO) private Long id;
    private String anonymousId;
    private String nicknameHash;
    private String emailCipher;
    private String emailIv;
    private String emailHash;
    private String algoVersion;
    private String salt;
    private Boolean emailVerified;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

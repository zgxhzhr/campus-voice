package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 登录会话（refresh token 轮转单位）：
 * 每次验证码登录/管理员登录创建独立会话，refresh 仅轮转该会话的 token_version，
 * 支持同一账号多设备/多标签页并行会话，互不踢下线；单个会话的旧 refresh token 仍会立即失效。
 */
@Data
@TableName("auth_session")
public class AuthSession {
    @TableId(type = IdType.AUTO) private Long id;
    private String sessionId;
    private Long userId;
    /** STUDENT / ADMIN */
    private String userType;
    /** 该会话当前 refresh token 版本，每次刷新原子 +1 */
    private Integer tokenVersion;
    private LocalDateTime expiresAt;
    private Boolean revoked;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

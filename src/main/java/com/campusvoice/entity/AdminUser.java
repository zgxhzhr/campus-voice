package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/** 管理员账号 */
@Data
@TableName("admin_user")
public class AdminUser {
    @TableId(type = IdType.AUTO) private Long id;
    private String username;
    private String passwordBcrypt;
    private String displayName;
    private String role;
    private Boolean locked;
    private LocalDateTime lockedUntil;
    private Integer failedAttempts;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

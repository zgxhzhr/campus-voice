package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/** 邮箱验证码 */
@Data
@TableName("email_code")
public class EmailCode {
    @TableId(type = IdType.AUTO) private Long id;
    private String emailHash;
    private String codeHash;
    /** 连续校验失败次数（持久化，多实例共享） */
    private Integer attempts;
    private LocalDateTime expiresAt;
    private Boolean used;
    private LocalDateTime createdAt;
}

package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 短信验证码（手机号仅存全局 HMAC，不落明文） */
@Data
@TableName("sms_code")
public class SmsCode {
    @TableId(type = IdType.AUTO) private Long id;
    private String phoneHmac;
    private String codeHash;
    private Integer attempts;
    private LocalDateTime expiresAt;
    private Boolean used;
    private String requestIp;
    private String deviceId;
    private LocalDateTime createdAt;
}

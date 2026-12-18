package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 密码登录请求（手机号或邮箱 + 登录密码；密码 UTF-8 字节边界在服务层校验） */
@Data
public class PasswordLoginRequest {
    @NotBlank(message = "手机号或邮箱必填")
    @Size(max = 254, message = "手机号或邮箱过长")
    private String identifier;

    @NotBlank(message = "密码必填")
    @Size(max = 128, message = "密码过长")
    private String password;
}

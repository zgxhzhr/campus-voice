package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 学生注册请求（手机号或邮箱 + 验证码 + 登录密码；验证码由登录验证码接口发送） */
@Data
public class RegisterRequest {
    @NotBlank(message = "手机号或邮箱必填")
    @Size(max = 254, message = "手机号或邮箱过长")
    private String identifier;

    @NotBlank(message = "验证码必填")
    @Size(max = 10, message = "验证码格式不正确")
    private String code;

    @NotBlank(message = "密码必填")
    @Size(max = 64, message = "密码不超过 64 个字符")
    private String password;
}

package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 验证码登录请求（手机号或邮箱 + 验证码；新用户验证通过后自动创建匿名账号） */
@Data
public class CodeLoginRequest {
    @NotBlank(message = "手机号或邮箱必填")
    @Size(max = 254, message = "手机号或邮箱过长")
    private String identifier;

    @NotBlank(message = "验证码必填")
    @Size(max = 10, message = "验证码格式不正确")
    private String code;
}

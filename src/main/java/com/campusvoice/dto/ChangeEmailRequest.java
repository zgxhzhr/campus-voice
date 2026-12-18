package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 换绑/绑定登录邮箱请求（先向新邮箱发送验证码，再提交邮箱 + 验证码确认） */
@Data
public class ChangeEmailRequest {
    @NotBlank(message = "新邮箱必填")
    @Size(max = 254, message = "邮箱过长")
    private String email;

    @NotBlank(message = "验证码必填")
    @Size(max = 10, message = "验证码格式不正确")
    private String code;
}

package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 管理员登录请求（输入长度边界：防止超长输入与 BCrypt 72 字节截断） */
@Data
public class AdminLoginRequest {
    @NotBlank(message = "账号必填")
    @Size(max = 64, message = "账号不超过 64 个字符")
    private String username;

    @NotBlank(message = "密码必填")
    @Size(max = 72, message = "密码不超过 72 个字符")
    private String password;
}

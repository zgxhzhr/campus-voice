package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 管理员登录请求 */
@Data
public class AdminLoginRequest {
    @NotBlank private String username;
    @NotBlank private String password;
}

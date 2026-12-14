package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 验证码验证请求 -> 返回匿名 token */
@Data
public class VerifyCodeRequest {
    @NotBlank(message = "邮箱必填") private String email;
    @NotBlank(message = "验证码必填") private String code;
}

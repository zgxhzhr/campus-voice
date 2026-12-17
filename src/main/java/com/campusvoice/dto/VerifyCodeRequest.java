package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 验证码验证请求 -> 返回匿名 token（长度边界 + 服务层 6 位数字校验） */
@Data
public class VerifyCodeRequest {
    @NotBlank(message = "邮箱必填")
    @Size(max = 254, message = "邮箱过长")
    private String email;

    @NotBlank(message = "验证码必填")
    @Size(max = 10, message = "验证码格式不正确")
    private String code;
}

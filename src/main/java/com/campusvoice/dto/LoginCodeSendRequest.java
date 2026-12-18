package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 登录验证码发送请求：identifier 可为手机号或邮箱（服务层自动识别并归一化） */
@Data
public class LoginCodeSendRequest {
    @NotBlank(message = "手机号或邮箱必填")
    @Size(max = 254, message = "手机号或邮箱过长")
    private String identifier;
}

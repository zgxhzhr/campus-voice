package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 发送短信验证码（绑定手机号，需学生登录态） */
@Data
public class SendSmsCodeRequest {
    @NotBlank(message = "手机号必填")
    @Size(max = 32, message = "手机号格式不正确")
    private String phone;
}

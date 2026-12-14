package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 发送邮箱验证码请求 */
@Data
public class SendCodeRequest {
    @NotBlank(message = "邮箱必填") private String email;
}

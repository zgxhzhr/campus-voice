package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 发送邮箱验证码请求（邮箱长度边界，服务层统一归一化为小写） */
@Data
public class SendCodeRequest {
    @NotBlank(message = "邮箱必填")
    @Size(max = 254, message = "邮箱过长")
    private String email;
}

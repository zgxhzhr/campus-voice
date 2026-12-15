package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 学号/姓名/手机身份绑定（手机号必须通过短信验证码验证） */
@Data
public class BindIdentityRequest {
    @NotBlank(message = "学号必填")
    @Size(max = 64, message = "学号格式不正确")
    private String studentNo;

    @NotBlank(message = "姓名必填")
    @Size(max = 64, message = "姓名格式不正确")
    private String name;

    @NotBlank(message = "手机号必填")
    @Size(max = 32, message = "手机号格式不正确")
    private String phone;

    @NotBlank(message = "短信验证码必填")
    @Size(max = 6, message = "验证码必须是 6 位数字")
    private String code;
}

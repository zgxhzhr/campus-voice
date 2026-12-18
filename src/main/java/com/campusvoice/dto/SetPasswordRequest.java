package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 设置/修改学生登录密码（已有密码时必须提供当前密码） */
@Data
public class SetPasswordRequest {
    @Size(max = 72, message = "当前密码过长")
    private String oldPassword;

    @NotBlank(message = "新密码必填")
    @Size(max = 64, message = "新密码不超过 64 个字符")
    private String newPassword;
}

package com.campusvoice.vo;

import lombok.Data;

/** 学生账号与安全信息（仅返回脱敏后的邮箱/手机号，不返回明文 PII） */
@Data
public class StudentAccountVO {
    private boolean hasEmail;
    /** 如 student@example.edu.cn -> s***@example.edu.cn */
    private String emailMasked;
    private boolean hasPhone;
    /** 如 13800138000 -> 138****8000 */
    private String phoneMasked;
    private boolean hasPassword;
}

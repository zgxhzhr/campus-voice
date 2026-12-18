package com.campusvoice.constant;

/** 风控行为类型（risk_action_log.action） */
public enum RiskAction {
    SEND_EMAIL_CODE,
    SEND_SMS_CODE,
    SUBMIT_FEEDBACK,
    URGE_FEEDBACK,
    COMMENT_FEEDBACK,
    ADMIN_COMMENT,
    IDENTITY_BIND_FAIL,
    IDENTITY_BIND_SUCCESS,
    /** 管理员登录失败（按 IP 频控，防口令爆破/撞库） */
    ADMIN_LOGIN_FAIL,
    /** 学生邮箱验证码校验失败（按 IP/设备频控，防撞码） */
    VERIFY_EMAIL_CODE_FAIL,
    /** 学生短信验证码校验失败（按 IP/设备频控，防撞码） */
    VERIFY_SMS_CODE_FAIL,
    /** 学生密码登录失败（按 IP 频控，防撞库/口令喷洒） */
    STUDENT_LOGIN_FAIL
}

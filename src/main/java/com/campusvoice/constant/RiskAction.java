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
    IDENTITY_BIND_SUCCESS
}

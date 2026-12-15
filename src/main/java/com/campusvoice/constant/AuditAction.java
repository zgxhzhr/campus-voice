package com.campusvoice.constant;

/** 审计日志 action_type */
public enum AuditAction {
    CLASSIFY, EMOTION, SIMILAR, SENSITIVE, DRAFT,
    MODIFY_TAG, MODIFY_EMOTION, MODIFY_STATUS,
    MERGE, REVOKE_PUBLISHED, BAN_USER, COMMENT, DELETE_COMMENT, LOGIN
}

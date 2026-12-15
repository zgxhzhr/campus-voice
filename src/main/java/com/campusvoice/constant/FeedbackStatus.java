package com.campusvoice.constant;

/** 意见状态机（DDD §2.2 / BRD §三） */
public enum FeedbackStatus {
    PENDING, HANDLING, REPLIED, CLOSED, PUBLICITY, REJECTED, MERGED
}

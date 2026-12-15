package com.campusvoice.event;

/** 管理员回复已提交（事务提交后监听发邮件，避免发信异常回滚回复） */
public record ReplyCreatedEvent(Long feedbackId, Long studentId, String title) {
}

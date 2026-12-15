package com.campusvoice.vo;

import lombok.Data;

import java.time.LocalDateTime;

/** 评论对外视图：不暴露评论人原始 ID */
@Data
public class FeedbackCommentVO {
    private Long id;
    private Long feedbackId;
    /** STUDENT / ADMIN */
    private String authorRole;
    /** 脱敏展示名（管理员 / 匿名同学#xxxx） */
    private String authorLabel;
    private String content;
    private LocalDateTime createdAt;
}

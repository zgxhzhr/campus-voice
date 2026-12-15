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
    /** 当前登录人是否可删除该评论（学生仅本人评论为 true；管理员可删任意评论，不依赖此字段） */
    private boolean mine;
    private LocalDateTime createdAt;
}

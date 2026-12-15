package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 意见广场评论：STUDENT / ADMIN 均可发表，管理员可管理删除 */
@Data
@TableName("feedback_comment")
public class FeedbackComment {
    @TableId(type = IdType.AUTO) private Long id;
    private Long feedbackId;
    /** STUDENT / ADMIN */
    private String authorRole;
    private Long authorId;
    private String content;
    @TableLogic private Boolean deleted;
    private LocalDateTime createdAt;
}

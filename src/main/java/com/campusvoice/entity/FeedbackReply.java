package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/** 回复历史（多轮） */
@Data
@TableName("feedback_reply")
public class FeedbackReply {
    @TableId(type = IdType.AUTO) private Long id;
    private Long feedbackId;
    private String senderRole;
    private String replyContent;
    private String replyType;
    private String aiDraftRef;
    private LocalDateTime createdAt;
}

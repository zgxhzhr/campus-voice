package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/** AI 审计日志（人机协同全过程留痕） */
@Data
@TableName("ai_audit_log")
public class AiAuditLog {
    @TableId(type = IdType.AUTO) private Long id;
    private Long feedbackId;
    private String actionType;
    private String targetField;
    private String aiOutput;
    /** 人工修改前的值 */
    private String oldValue;
    /** 人工修改后的值（或 AI 输出摘要） */
    private String humanInput;
    private String humanAction;
    private Long executedBy;
    private String aiProvider;
    private Integer durationMs;
    private Boolean success;
    private String errorMsg;
    private String promptSnippet;
    private LocalDateTime createdAt;
}

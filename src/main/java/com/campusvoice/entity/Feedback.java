package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 意见主表 */
@Data
@TableName("feedback")
public class Feedback {
    @TableId(type = IdType.AUTO) private Long id;
    private Long studentId;
    private String title;
    private String content;
    private Integer tagId;
    private String emotion;
    private BigDecimal emotionScore;
    private String status;
    private BigDecimal aiConfidence;
    private Long mergedFromId;
    private String aiFlagged;
    /** 代催/附议数（广场热排序与管理员队列排序权重） */
    private Integer urgeCount;
    private Integer commentCount;
    /** HMAC(pepper, 归一化标题+正文)，内容去重 */
    private String contentHash;
    private LocalDateTime publicityStartAt;
    private LocalDateTime publicityUntil;
    private LocalDateTime revokedAt;
    private String revokeReason;
    @TableLogic private Boolean deleted;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

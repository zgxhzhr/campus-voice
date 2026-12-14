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
    @TableLogic private Boolean deleted;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/** 意见图片 */
@Data
@TableName("feedback_image")
public class FeedbackImage {
    @TableId(type = IdType.AUTO) private Long id;
    private Long feedbackId;
    private String minioPath;
    private String fileName;
    private Integer fileSize;
    private String mimeType;
    private LocalDateTime createdAt;
}

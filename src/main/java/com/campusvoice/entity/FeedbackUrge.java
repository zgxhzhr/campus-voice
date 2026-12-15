package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 意见代催（附议提权）：同一学生对同一意见唯一 */
@Data
@TableName("feedback_urge")
public class FeedbackUrge {
    @TableId(type = IdType.AUTO) private Long id;
    private Long feedbackId;
    private Long studentId;
    private LocalDateTime createdAt;
}

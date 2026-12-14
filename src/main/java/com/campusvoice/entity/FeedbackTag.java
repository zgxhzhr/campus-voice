package com.campusvoice.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

/** 分类标签 */
@Data
@TableName("feedback_tag")
public class FeedbackTag {
    @TableId(type = IdType.AUTO) private Integer id;
    private String name;
    private String color;
    private LocalDateTime createdAt;
}

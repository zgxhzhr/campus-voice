package com.campusvoice.vo;

import com.campusvoice.entity.Feedback;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 意见广场列表项：Feedback 全字段 + 当前用户是否已代催 */
@Data
@EqualsAndHashCode(callSuper = true)
public class FeedbackSquareVO extends Feedback {
    private boolean urgedByMe;
}

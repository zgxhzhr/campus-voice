package com.campusvoice.vo;

import com.campusvoice.entity.Feedback;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/** 意见详情：Feedback 全字段 + 图片列表（问题清单 A1） */
@Data
@EqualsAndHashCode(callSuper = true)
public class FeedbackDetailVO extends Feedback {
    private List<ImageVO> images;
}

package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 提交意见请求（图片走 multipart 单独上传） */
@Data
public class SubmitFeedbackRequest {
    @NotBlank(message = "标题必填") @Size(max = 100, message = "标题不超过100字") private String title;
    @NotBlank(message = "内容必填") @Size(max = 1000, message = "内容不超过1000字") private String content;
    private Integer tagId;
}

package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 回复/补充反馈请求 */
@Data
public class ReplyRequest {
    @NotBlank(message = "回复内容必填") private String content;
}

package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 回复/补充反馈请求 */
@Data
public class ReplyRequest {
    @NotBlank(message = "回复内容必填")
    @Size(max = 1000, message = "回复内容不超过 1000 字")
    private String content;
}

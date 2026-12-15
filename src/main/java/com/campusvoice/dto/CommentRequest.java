package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 意见广场评论请求（原文存储） */
@Data
public class CommentRequest {
    @NotBlank(message = "评论内容必填")
    @Size(max = 500, message = "评论内容不超过 500 字")
    private String content;
}

package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 状态流转请求 */
@Data
public class StatusChangeRequest {
    @NotBlank(message = "目标状态必填") private String targetStatus;
    private String reason;
}

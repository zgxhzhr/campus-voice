package com.campusvoice.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

/** 撤销已发布提交（进入公示期）请求 */
@Data
public class RevokeRequest {
    @Size(max = 200, message = "撤销原因不超过 200 字")
    private String reason;
}

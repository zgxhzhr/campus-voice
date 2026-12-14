package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 刷新 token 请求 */
@Data
public class RefreshTokenRequest {
    @NotBlank(message = "refreshToken 必填") private String refreshToken;
}

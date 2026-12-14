package com.campusvoice.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

/** 认证响应：token + refreshToken */
@Data
@AllArgsConstructor
public class TokenResponse {
    private String token;
    private String refreshToken;
    private String type;
}

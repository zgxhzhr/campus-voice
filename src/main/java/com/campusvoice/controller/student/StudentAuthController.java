package com.campusvoice.controller.student;

import com.campusvoice.dto.*;
import com.campusvoice.entity.Feedback;
import com.campusvoice.service.AuthService;
import com.campusvoice.service.FeedbackService;
import com.campusvoice.util.JwtUtil;
import com.campusvoice.vo.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/** 学生端认证接口（DDD §5.1，免认证白名单） */
@RestController
@RequestMapping("/api/v1/student/auth")
@RequiredArgsConstructor
public class StudentAuthController {
    private final AuthService authService;

    @Value("${security.verify-code-cooldown-seconds:60}") private int cooldownSeconds;

    /** 发送邮箱验证码；dev 降级时 devCode 非空（前端展示） */
    @PostMapping("/send-code")
    public ApiResponse<Map<String, Object>> sendCode(@Valid @RequestBody SendCodeRequest req) {
        String devCode = authService.sendCode(req.getEmail());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sent", true);
        data.put("cooldownSeconds", cooldownSeconds); // 问题清单 B3：规则单一来源
        if (devCode != null) data.put("devCode", devCode);
        return ApiResponse.ok(data);
    }

    /** 验证后返回匿名 token */
    @PostMapping("/verify-code")
    public ApiResponse<TokenResponse> verifyCode(@Valid @RequestBody VerifyCodeRequest req) {
        return ApiResponse.ok(authService.verifyCode(req.getEmail(), req.getCode()));
    }

    /** 刷新 token：仅接受学生域的 refresh token（免 Authorization 头） */
    @PostMapping("/refresh-token")
    public ApiResponse<TokenResponse> refresh(@Valid @RequestBody RefreshTokenRequest req) {
        return ApiResponse.ok(authService.refresh(req.getRefreshToken(), JwtUtil.TYPE_STUDENT));
    }

    /** 退出登录：吊销当前会话，access/refresh token 立即失效 */
    @PostMapping("/logout")
    public ApiResponse<Void> logout(@RequestHeader("Authorization") String authorization) {
        String token = authorization == null ? null
                : (authorization.startsWith("Bearer ") ? authorization.substring(7).trim() : authorization.trim());
        authService.logout(token);
        return ApiResponse.ok(null);
    }
}

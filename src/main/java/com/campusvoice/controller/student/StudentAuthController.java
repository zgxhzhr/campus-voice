package com.campusvoice.controller.student;

import com.campusvoice.dto.*;
import com.campusvoice.entity.Feedback;
import com.campusvoice.service.AuthService;
import com.campusvoice.service.FeedbackService;
import com.campusvoice.vo.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/** 学生端认证接口（DDD §5.1，免认证白名单） */
@RestController
@RequestMapping("/api/v1/student/auth")
@RequiredArgsConstructor
public class StudentAuthController {
    private final AuthService authService;

    /** 发送邮箱验证码；dev 降级时 devCode 非空（前端展示） */
    @PostMapping("/send-code")
    public ApiResponse<Map<String, Object>> sendCode(@Valid @RequestBody SendCodeRequest req) {
        String devCode = authService.sendCode(req.getEmail());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sent", true);
        if (devCode != null) data.put("devCode", devCode);
        return ApiResponse.ok(data);
    }

    /** 验证后返回匿名 token */
    @PostMapping("/verify-code")
    public ApiResponse<TokenResponse> verifyCode(@Valid @RequestBody VerifyCodeRequest req) {
        return ApiResponse.ok(authService.verifyCode(req.getEmail(), req.getCode()));
    }

    /** 刷新 token */
    @PostMapping("/refresh-token")
    public ApiResponse<TokenResponse> refresh(@Valid @RequestBody RefreshTokenRequest req) {
        return ApiResponse.ok(authService.refresh(req.getRefreshToken()));
    }
}

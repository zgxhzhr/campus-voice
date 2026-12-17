package com.campusvoice.controller.admin;

import com.campusvoice.dto.AdminLoginRequest;
import com.campusvoice.dto.RefreshTokenRequest;
import com.campusvoice.dto.TokenResponse;
import com.campusvoice.entity.Feedback;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.service.AdminService;
import com.campusvoice.service.AuthService;
import com.campusvoice.service.FeedbackService;
import com.campusvoice.service.StatsService;
import com.campusvoice.util.JwtUtil;
import com.campusvoice.vo.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 管理员认证接口（DDD §5.2） */
@RestController
@RequestMapping("/api/v1/admin/auth")
@RequiredArgsConstructor
public class AdminAuthController {
    private final AdminService adminService;
    private final AuthService authService;

    @PostMapping("/login")
    public ApiResponse<TokenResponse> login(@Valid @RequestBody AdminLoginRequest req) {
        return ApiResponse.ok(adminService.login(req.getUsername(), req.getPassword()));
    }

    /** 刷新 token：仅接受管理员域的 refresh token（免 Authorization 头） */
    @PostMapping("/refresh-token")
    public ApiResponse<TokenResponse> refresh(@Valid @RequestBody RefreshTokenRequest req) {
        return ApiResponse.ok(authService.refresh(req.getRefreshToken(), JwtUtil.TYPE_ADMIN));
    }

    /** 退出登录：吊销当前会话，access/refresh token 立即失效 */
    @PostMapping("/logout")
    public ApiResponse<Void> logout(@RequestHeader("Authorization") String authorization) {
        authService.logout(stripBearer(authorization));
        return ApiResponse.ok(null);
    }

    private static String stripBearer(String authorization) {
        if (authorization == null) return null;
        return authorization.startsWith("Bearer ") ? authorization.substring(7).trim() : authorization.trim();
    }
}

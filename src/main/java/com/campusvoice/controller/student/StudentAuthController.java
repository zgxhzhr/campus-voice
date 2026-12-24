package com.campusvoice.controller.student;

import com.campusvoice.dto.*;
import com.campusvoice.entity.Feedback;
import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.service.AuthService;
import com.campusvoice.service.FeedbackService;
import com.campusvoice.service.MaskingService;
import com.campusvoice.util.JwtUtil;
import com.campusvoice.vo.ApiResponse;
import com.campusvoice.vo.StudentAccountVO;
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
    @Value("${sms.cooldown-seconds:60}") private int smsCooldownSeconds;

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

    // ================= v1.3 手机号/邮箱 + 验证码/密码登录 =================

    /** 发送登录验证码：identifier 自动识别为手机号（短信）或邮箱（邮件） */
    @PostMapping("/login/code/send")
    public ApiResponse<Map<String, Object>> sendLoginCode(@Valid @RequestBody LoginCodeSendRequest req) {
        boolean phone = MaskingService.looksLikePhone(req.getIdentifier() == null ? "" : req.getIdentifier().trim());
        String devCode = authService.sendLoginCode(req.getIdentifier());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sent", true);
        data.put("channel", phone ? "sms" : "email");
        data.put("cooldownSeconds", phone ? smsCooldownSeconds : cooldownSeconds);
        if (devCode != null) data.put("devCode", devCode);
        return ApiResponse.ok(data);
    }

    /** 验证码登录/注册：手机号或邮箱 + 6 位验证码 */
    @PostMapping("/login/code")
    public ApiResponse<TokenResponse> loginByCode(@Valid @RequestBody CodeLoginRequest req) {
        return ApiResponse.ok(authService.loginByCode(req.getIdentifier(), req.getCode()));
    }

    /** 密码登录：手机号或邮箱 + 登录密码 */
    @PostMapping("/login/password")
    public ApiResponse<TokenResponse> loginByPassword(@Valid @RequestBody PasswordLoginRequest req) {
        return ApiResponse.ok(authService.loginByPassword(req.getIdentifier(), req.getPassword()));
    }

    /** 注册：手机号或邮箱 + 验证码 + 登录密码；账号已存在返回 409，成功后直接签发登录 token */
    @PostMapping("/register")
    public ApiResponse<TokenResponse> register(@Valid @RequestBody RegisterRequest req) {
        return ApiResponse.ok(authService.register(req.getIdentifier(), req.getCode(), req.getPassword()));
    }

    /** 当前账号安全信息（脱敏邮箱/手机号、是否已设置密码） */
    @GetMapping("/account")
    public ApiResponse<StudentAccountVO> account() {
        AuthContext.requireStudent();
        return ApiResponse.ok(authService.accountInfo(AuthContext.userId()));
    }

    /** 设置/修改登录密码（已有密码时需提供当前密码） */
    @PostMapping("/password")
    public ApiResponse<StudentAccountVO> setPassword(@Valid @RequestBody SetPasswordRequest req) {
        AuthContext.requireStudent();
        return ApiResponse.ok(authService.setPassword(AuthContext.userId(), req.getOldPassword(), req.getNewPassword()));
    }

    /** 向新邮箱发送换绑验证码 */
    @PostMapping("/email/send-code")
    public ApiResponse<Map<String, Object>> sendChangeEmailCode(@Valid @RequestBody SendCodeRequest req) {
        AuthContext.requireStudent();
        String devCode = authService.sendChangeEmailCode(AuthContext.userId(), req.getEmail());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sent", true);
        data.put("cooldownSeconds", cooldownSeconds);
        if (devCode != null) data.put("devCode", devCode);
        return ApiResponse.ok(data);
    }

    /** 邮箱换绑/绑定：新邮箱 + 验证码 */
    @PostMapping("/email/change")
    public ApiResponse<StudentAccountVO> changeEmail(@Valid @RequestBody ChangeEmailRequest req) {
        AuthContext.requireStudent();
        return ApiResponse.ok(authService.changeEmail(AuthContext.userId(), req.getEmail(), req.getCode()));
    }
}

package com.campusvoice.controller.student;

import com.campusvoice.dto.BindIdentityRequest;
import com.campusvoice.dto.SendSmsCodeRequest;
import com.campusvoice.service.SmsService;
import com.campusvoice.service.StudentIdentityService;
import com.campusvoice.vo.ApiResponse;
import com.campusvoice.vo.IdentityBindingVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 学生身份绑定接口（需邮箱验证码登录后的学生 token，不在免认证白名单）：
 * - POST /sms/send-code 发送手机短信验证码（绑定手机号，必填且必须验证）
 * - POST /identity/bind 提交学号/姓名/手机+短信验证码完成绑定
 * - GET  /identity 查询绑定状态（脱敏）
 */
@RestController
@RequestMapping("/api/v1/student/auth")
@RequiredArgsConstructor
public class StudentIdentityController {
    private final StudentIdentityService identityService;
    private final SmsService smsService;

    @PostMapping("/sms/send-code")
    public ApiResponse<Map<String, Object>> sendSmsCode(@Valid @RequestBody SendSmsCodeRequest req) {
        String devCode = identityService.sendSmsCode(req.getPhone());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sent", true);
        data.put("cooldownSeconds", smsService.cooldownSeconds());
        if (devCode != null) data.put("devCode", devCode);
        return ApiResponse.ok(data);
    }

    @PostMapping("/identity/bind")
    public ApiResponse<IdentityBindingVO> bind(@Valid @RequestBody BindIdentityRequest req) {
        return ApiResponse.ok(identityService.bind(req));
    }

    @GetMapping("/identity")
    public ApiResponse<IdentityBindingVO> status() {
        return ApiResponse.ok(identityService.status());
    }
}

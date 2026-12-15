package com.campusvoice.controller.admin;

import com.campusvoice.interceptor.AuthContext;
import com.campusvoice.service.StatsService;
import com.campusvoice.vo.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 管理员统计面板接口（DDD §5.2） */
@RestController
@RequestMapping("/api/v1/admin/stats")
@RequiredArgsConstructor
public class AdminStatController {
    private final StatsService statsService;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview() {
        AuthContext.requireAdmin();
        return ApiResponse.ok(statsService.overview());
    }
}

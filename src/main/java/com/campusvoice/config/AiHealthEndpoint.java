package com.campusvoice.config;

import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.service.ai.AiGateway;
import com.campusvoice.util.JwtUtil;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 健康检查接口：GET /actuator/ai-health。
 * 安全收紧（10_后端修改文档 P1-1/P1-8）：仅管理员 token 可访问；
 * 只读 AiGateway 的缓存状态，不触发任何模型请求。
 */
@RestController
@RequiredArgsConstructor
public class AiHealthEndpoint {
    private final AiGateway aiGateway;
    private final JwtUtil jwtUtil;

    @GetMapping("/actuator/ai-health")
    public Map<String, Object> health(@RequestHeader(value = "Authorization", required = false) String header) {
        requireAdmin(header);
        Map<String, Object> result = new LinkedHashMap<>();
        boolean healthy = aiGateway.isHealthy();
        result.put("status", healthy ? "UP" : "DEGRADED");
        result.put("provider", aiGateway.currentProvider());
        result.put("fallbackAvailable", true);
        return result;
    }

    private void requireAdmin(String header) {
        if (header == null || !header.startsWith("Bearer ")) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "缺少或格式错误的 Authorization 头");
        }
        Claims claims;
        try {
            claims = jwtUtil.parse(header.substring(7));
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "token 无效或已过期");
        }
        if (!JwtUtil.TYPE_ADMIN.equals(jwtUtil.type(claims))) {
            throw new BizException(ErrorCode.FORBIDDEN, "管理员权限不足");
        }
    }
}

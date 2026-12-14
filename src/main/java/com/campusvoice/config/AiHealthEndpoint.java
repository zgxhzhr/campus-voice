package com.campusvoice.config;

import com.campusvoice.service.ai.AiGateway;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/** 自定义 Actuator 端点：/actuator/ai-health，用于判断 AI 服务是否可用 */
@Component
@Endpoint(id = "ai-health")
@RequiredArgsConstructor
public class AiHealthEndpoint {
    private final AiGateway aiGateway;

    @ReadOperation
    public Map<String, Object> health() {
        Map<String, Object> result = new LinkedHashMap<>();
        boolean healthy = aiGateway.isHealthy();
        result.put("status", healthy ? "UP" : "DEGRADED");
        result.put("provider", aiGateway.currentProvider());
        result.put("fallbackAvailable", true);
        return result;
    }
}

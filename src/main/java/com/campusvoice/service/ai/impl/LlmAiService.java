package com.campusvoice.service.ai.impl;

import com.campusvoice.service.ai.AiService;
import com.campusvoice.service.ai.dto.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/**
 * 大模型实现（04_DDD §4）：调用 OpenAI 兼容 API（通义千问/DeepSeek 等），
 * 改 ai.provider + ai.base-url + ai.model 配置即可切换供应商。
 * 任何异常/超时由 AiGateway 捕获并自动降级到 FallbackAiService。
 */
@Slf4j
@Service
@Order(10)
@ConditionalOnProperty(name = "ai.provider", havingValue = "llm", matchIfMissing = false)
public class LlmAiService implements AiService {

    @Value("${ai.api-key:}") private String apiKey;
    @Value("${ai.base-url:}") private String baseUrl;
    @Value("${ai.model:qwen-plus}") private String model;
    @Value("${ai.timeout-ms:5000}") private long timeoutMs;
    @Value("${ai.prompts.classify:}") private String classifyPrompt;
    @Value("${ai.prompts.emotion:}") private String emotionPrompt;
    @Value("${ai.prompts.draft:}") private String draftPrompt;
    @Value("${ai.prompts.sensitive:}") private String sensitivePrompt;

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();

    /** 调用 OpenAI 兼容 chat/completions，返回助手文本 */
    private String chat(String system, String user) throws Exception {
        if (baseUrl == null || baseUrl.isBlank()) throw new IllegalStateException("ai.base-url 未配置");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", user)
        ));
        body.put("temperature", 0.2);
        String json = mapper.writeValueAsString(body);
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .timeout(Duration.ofMillis(timeoutMs))
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() / 100 != 2) throw new IllegalStateException("AI API 返回 " + resp.statusCode());
        JsonNode root = mapper.readTree(resp.body());
        return root.path("choices").path(0).path("message").path("content").asText("");
    }

    /** 从模型输出中提取 JSON（兼容 ```json 包裹） */
    private JsonNode parseJson(String text) throws Exception {
        String s = text.trim();
        int start = s.indexOf('{'), end = s.lastIndexOf('}');
        if (start >= 0 && end > start) s = s.substring(start, end + 1);
        return mapper.readTree(s);
    }

    @Override
    public ClassificationResult classify(String text) {
        try {
            JsonNode j = parseJson(chat(classifyPrompt, text));
            String cat = j.path("category").asText("UNCERTAIN");
            double conf = j.path("confidence").asDouble(0.0);
            if ("UNCERTAIN".equals(cat) || conf < 0.7) return ClassificationResult.uncertain(conf);
            return new ClassificationResult(cat, conf);
        } catch (Exception e) {
            throw new AiUnavailable("分类调用失败", e);
        }
    }

    @Override
    public EmotionResult analyzeEmotion(String text) {
        try {
            JsonNode j = parseJson(chat(emotionPrompt, text));
            List<String> kw = new ArrayList<>();
            j.path("keywords").forEach(n -> kw.add(n.asText()));
            return new EmotionResult(j.path("polarity").asText("NEUTRAL"), j.path("intensity").asDouble(0.0), kw);
        } catch (Exception e) {
            throw new AiUnavailable("情绪分析调用失败", e);
        }
    }

    @Override
    public List<SimilarFeedback> findSimilar(String text, Long excludeId) {
        // 向量检索需要 embedding 服务，MVP 由上层关键词匹配兜底
        return List.of();
    }

    @Override
    public List<String> detectSensitive(String text) {
        try {
            JsonNode j = parseJson(chat(sensitivePrompt, text));
            List<String> kw = new ArrayList<>();
            j.path("keywords").forEach(n -> kw.add(n.asText()));
            return kw;
        } catch (Exception e) {
            throw new AiUnavailable("敏感词检测调用失败", e);
        }
    }

    @Override
    public String generateReplyDraft(String feedbackContent, List<String> historicalReplies) {
        try {
            String templates = historicalReplies == null ? "" : String.join("\n", historicalReplies);
            String user = draftPrompt.replace("{{templates}}", templates).replace("{{feedback_text}}", feedbackContent);
            String draft = chat("你是校园意见回复助手。", user);
            return draft.isBlank() ? "" : draft;
        } catch (Exception e) {
            throw new AiUnavailable("草稿生成调用失败", e);
        }
    }

    @Override
    public List<String> suggestTags(String prefix) {
        return List.of("教学", "后勤", "设施", "安全", "其他");
    }

    @Override
    public boolean isHealthy() {
        try {
            return !chat("回复 OK", "test").isBlank();
        } catch (Exception e) {
            log.warn("AI 健康检查失败: {}", e.getMessage());
            return false;
        }
    }

    @Override public String provider() { return model; }

    /** 内部信号异常：由 AiGateway 捕获后降级 */
    public static class AiUnavailable extends RuntimeException {
        public AiUnavailable(String msg, Throwable cause) { super(msg, cause); }
    }
}

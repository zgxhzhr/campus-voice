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
 *
 * 修复（10_后端修改文档 P1-2）：模型输出做白名单与范围校验，
 * confidence/intensity 限制到 [0,1]，category/polarity 非法值降级为 UNCERTAIN/NEUTRAL。
 */
@Slf4j
@Service
@Order(10)
@ConditionalOnProperty(name = "ai.provider", havingValue = "llm", matchIfMissing = false)
public class LlmAiService implements AiService {

    private static final Set<String> ALLOWED_CATEGORIES = Set.of("教学", "后勤", "设施", "安全", "其他");
    private static final Set<String> ALLOWED_POLARITIES = Set.of("POSITIVE", "NEGATIVE", "NEUTRAL");
    private static final int MAX_KEYWORDS = 20;
    private static final int MAX_KEYWORD_LEN = 50;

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
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new IllegalStateException("AI API 响应缺少 choices");
        }
        return choices.path(0).path("message").path("content").asText("");
    }

    /** 从模型输出中提取 JSON（兼容 ```json 包裹）；空文本/非法 JSON 抛异常走降级 */
    private JsonNode parseJson(String text) throws Exception {
        if (text == null || text.isBlank()) throw new IllegalStateException("AI 响应为空");
        String s = text.trim();
        int start = s.indexOf('{'), end = s.lastIndexOf('}');
        if (start >= 0 && end > start) s = s.substring(start, end + 1);
        JsonNode node = mapper.readTree(s);
        if (node == null || !node.isObject()) throw new IllegalStateException("AI 响应不是 JSON 对象");
        return node;
    }

    /** 数值清洗：非有限值按 0，结果限制到 [0,1] */
    static double clamp01(double value) {
        if (!Double.isFinite(value)) return 0.0;
        return Math.max(0.0, Math.min(1.0, value));
    }

    /** 字符串列表清洗：去空、截断、限制数量 */
    private List<String> cleanKeywords(JsonNode arr) {
        List<String> out = new ArrayList<>();
        if (arr == null || !arr.isArray()) return out;
        for (JsonNode n : arr) {
            if (out.size() >= MAX_KEYWORDS) break;
            String kw = n == null ? "" : n.asText("").trim();
            if (kw.isEmpty()) continue;
            out.add(kw.length() > MAX_KEYWORD_LEN ? kw.substring(0, MAX_KEYWORD_LEN) : kw);
        }
        return out;
    }

    @Override
    public ClassificationResult classify(String text) {
        try {
            JsonNode j = parseJson(chat(classifyPrompt, text));
            String cat = j.path("category").asText("UNCERTAIN").trim();
            double conf = clamp01(j.path("confidence").asDouble(0.0));
            if (!ALLOWED_CATEGORIES.contains(cat) || conf < 0.7) return ClassificationResult.uncertain(conf);
            return new ClassificationResult(cat, conf);
        } catch (Exception e) {
            throw new AiUnavailable("分类调用失败", e);
        }
    }

    @Override
    public EmotionResult analyzeEmotion(String text) {
        try {
            JsonNode j = parseJson(chat(emotionPrompt, text));
            String polarity = j.path("polarity").asText("NEUTRAL").trim().toUpperCase(Locale.ROOT);
            if (!ALLOWED_POLARITIES.contains(polarity)) polarity = "NEUTRAL";
            double intensity = clamp01(j.path("intensity").asDouble(0.0));
            return new EmotionResult(polarity, intensity, cleanKeywords(j.path("keywords")));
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
            // 明确 hit=false 时不返回关键词；未提供 hit 字段时按 keywords 处理
            if (j.has("hit") && !j.path("hit").asBoolean(true)) return List.of();
            return cleanKeywords(j.path("keywords"));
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
            return draft == null ? "" : draft.trim();
        } catch (Exception e) {
            throw new AiUnavailable("草稿生成调用失败", e);
        }
    }

    @Override
    public List<String> suggestTags(String prefix) {
        return List.of("教学", "后勤", "设施", "安全", "其他");
    }

    /**
     * 健康状态由 AiGateway 依据真实调用结果缓存，这里不再主动调用模型，
     * 避免健康检查/每次业务调用都产生额外 LLM 请求。
     */
    @Override
    public boolean isHealthy() {
        return baseUrl != null && !baseUrl.isBlank();
    }

    @Override public String provider() { return model; }

    /** 内部信号异常：由 AiGateway 捕获后降级 */
    public static class AiUnavailable extends RuntimeException {
        public AiUnavailable(String msg, Throwable cause) { super(msg, cause); }
    }
}

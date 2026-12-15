package com.campusvoice.service.ai;

import com.campusvoice.constant.AuditAction;
import com.campusvoice.entity.AiAuditLog;
import com.campusvoice.mapper.AiAuditLogMapper;
import com.campusvoice.service.ai.dto.*;
import com.campusvoice.service.ai.impl.FallbackAiService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Supplier;

/**
 * AI 网关：业务代码唯一入口。
 * 优先调用大模型实现，失败自动降级到 FallbackAiService，全程写 ai_audit_log。
 *
 * 修复（10_后端修改文档 P0-5 / P1-1）：
 * - 健康状态缓存 + 失败退避，每次动作只解析一次 provider；不再在每次调用前发真实探活请求；
 * - isHealthy()/currentProvider() 只读缓存状态，不触发任何大模型 HTTP 请求（供 /actuator/ai-health）；
 * - 审计日志完整记录 feedbackId、targetField、oldValue（改前）、humanInput（改后）、executedBy（操作人）；
 * - human_input/old_value 按列宽截断，写入失败输出 ERROR 日志并重试一次。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiGateway {

    private static final int MAX_HUMAN_INPUT = 1000;
    private static final int MAX_OLD_VALUE = 500;
    private static final int MAX_PROMPT = 1000;
    private static final int MAX_ERROR_MSG = 500;

    private final List<AiService> aiServices;
    private final AiAuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;
    private final FallbackAiService fallback;

    @Value("${ai.enabled:true}") private boolean aiEnabled;
    @Value("${ai.health-cache-seconds:60}") private long healthCacheSeconds;
    @Value("${ai.health-backoff-seconds:30}") private long healthBackoffSeconds;

    /** 健康状态缓存：最近一次真实调用结果；unknown 时不主动探活 */
    private volatile boolean healthKnown = false;
    private volatile boolean healthy = true;
    private volatile long lastCheckAt = 0L;
    private volatile long backoffUntil = 0L;

    /** 非降级实现候选（不触发任何网络请求） */
    private AiService llmCandidate() {
        if (!aiEnabled) return null;
        for (AiService s : aiServices) {
            if (!(s instanceof FallbackAiService)) return s;
        }
        return null;
    }

    /**
     * 解析本次调用使用的实现：每次动作只解析一次。
     * 退避期内（上次真实调用失败且未到重试时间）直接返回 fallback，不再发起外部请求。
     */
    private AiService resolvePrimary() {
        if (!aiEnabled) return fallback;
        AiService candidate = llmCandidate();
        if (candidate == null) return fallback;
        long now = System.currentTimeMillis();
        if (healthKnown && !healthy) {
            if (now < backoffUntil) return fallback;
            // 退避到期：允许再尝试一次真实调用，由结果刷新缓存
        }
        // 健康缓存 TTL 仅用于状态展示新鲜度；TTL 内不会额外探活，到期后也由真实调用结果刷新
        if (healthKnown && healthy && healthCacheSeconds > 0
                && now - lastCheckAt > healthCacheSeconds * 1000L) {
            healthKnown = false;
        }
        return candidate;
    }

    private void markSuccess(AiService svc) {
        if (svc instanceof FallbackAiService) return;
        healthy = true;
        healthKnown = true;
        lastCheckAt = System.currentTimeMillis();
        backoffUntil = 0L;
    }

    private void markFailure() {
        healthy = false;
        healthKnown = true;
        lastCheckAt = System.currentTimeMillis();
        backoffUntil = lastCheckAt + Math.max(1, healthBackoffSeconds) * 1000L;
    }

    /** 通用执行：主实现失败 -> 标记退避 + 降级 + 审计（feedbackId/executedBy 等字段完整） */
    private <T> T execute(AiService svc, AuditAction action, Long feedbackId, String promptSnippet,
                          Supplier<T> primaryCall, Supplier<T> fallbackCall) {
        long start = System.currentTimeMillis();
        try {
            T result = primaryCall.get();
            markSuccess(svc);
            writeAudit(action, feedbackId, null, null, result == null ? null : String.valueOf(result),
                    "CONFIRMED", svc.provider(), null,
                    (int) (System.currentTimeMillis() - start), true, null, promptSnippet, result);
            return result;
        } catch (Exception e) {
            markFailure();
            log.warn("AI {} 调用失败，降级到 fallback: {}", action, e.getMessage());
            T result = fallbackCall.get();
            writeAudit(action, feedbackId, null, null, result == null ? null : String.valueOf(result),
                    "MODIFIED", "fallback(degraded)", null,
                    (int) (System.currentTimeMillis() - start), false, truncate(e.getMessage(), MAX_ERROR_MSG),
                    promptSnippet, result);
            return result;
        }
    }

    public ClassificationResult classify(String text, Long feedbackId) {
        AiService svc = resolvePrimary();
        return execute(svc, AuditAction.CLASSIFY, feedbackId, "classify: " + abbreviate(text),
                () -> svc.classify(text), () -> fallback.classify(text));
    }

    public EmotionResult analyzeEmotion(String text, Long feedbackId) {
        AiService svc = resolvePrimary();
        return execute(svc, AuditAction.EMOTION, feedbackId, "emotion: " + abbreviate(text),
                () -> svc.analyzeEmotion(text), () -> fallback.analyzeEmotion(text));
    }

    public List<SimilarFeedback> findSimilar(String text, Long excludeId, Long feedbackId) {
        AiService svc = resolvePrimary();
        return execute(svc, AuditAction.SIMILAR, feedbackId, "similar: " + abbreviate(text),
                () -> svc.findSimilar(text, excludeId), () -> fallback.findSimilar(text, excludeId));
    }

    public List<String> detectSensitive(String text, Long feedbackId) {
        AiService svc = resolvePrimary();
        return execute(svc, AuditAction.SENSITIVE, feedbackId, "sensitive: " + abbreviate(text),
                () -> svc.detectSensitive(text), () -> fallback.detectSensitive(text));
    }

    public String generateReplyDraft(String content, List<String> templates, Long feedbackId) {
        AiService svc = resolvePrimary();
        return execute(svc, AuditAction.DRAFT, feedbackId, "draft: " + abbreviate(content),
                () -> svc.generateReplyDraft(content, templates),
                () -> fallback.generateReplyDraft(content, templates));
    }

    public List<String> suggestTags(String prefix) {
        return resolvePrimary().suggestTags(prefix);
    }

    /** 人工修改 AI 结果 -> 写审计：targetField、oldValue、newValue(humanInput)、executedBy=adminId */
    public void auditManual(AuditAction action, Long feedbackId, String targetField,
                            String oldValue, String newValue, Long adminId) {
        writeAudit(action, feedbackId, targetField, oldValue, newValue, "MODIFIED", "human", adminId,
                0, true, null, "人工修改: " + targetField, newValue);
    }

    /** 只读缓存状态，不触发真实模型请求（/actuator/ai-health 使用） */
    public boolean isHealthy() {
        if (!aiEnabled) return false;
        AiService candidate = llmCandidate();
        if (candidate == null) return true; // 未配置 llm provider，仅 fallback 可用
        if (!healthKnown) return true;       // 尚未观测到失败，乐观返回，不主动探活
        return healthy;
    }

    /** 只读缓存状态，不触发真实模型请求 */
    public String currentProvider() {
        if (!aiEnabled) return fallback.provider();
        AiService candidate = llmCandidate();
        if (candidate == null) return fallback.provider();
        if (healthKnown && !healthy) return fallback.provider();
        return candidate.provider();
    }

    private void writeAudit(AuditAction action, Long feedbackId, String targetField,
                            String oldValue, String newValue, String humanAction, String provider,
                            Long executedBy, int durationMs, boolean success, String errorMsg,
                            String promptSnippet, Object output) {
        AiAuditLog row = new AiAuditLog();
        row.setFeedbackId(feedbackId);
        row.setActionType(action.name());
        row.setTargetField(targetField);
        row.setOldValue(truncate(oldValue, MAX_OLD_VALUE));
        row.setHumanInput(truncate(newValue, MAX_HUMAN_INPUT));
        row.setHumanAction(humanAction);
        row.setExecutedBy(executedBy);
        row.setAiProvider(provider);
        row.setDurationMs(durationMs);
        row.setSuccess(success);
        row.setErrorMsg(errorMsg);
        row.setPromptSnippet(truncate(promptSnippet, MAX_PROMPT));
        try {
            String json = output == null ? null : objectMapper.writeValueAsString(output);
            row.setAiOutput(json);
        } catch (Exception e) {
            row.setAiOutput(null);
        }
        // 写入失败重试一次；仍失败输出 ERROR 级别并保留字段信息，便于告警/排查
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                auditLogMapper.insert(row);
                return;
            } catch (Exception e) {
                if (attempt == 2) {
                    log.error("审计日志写入失败（已重试）: action={} feedbackId={} targetField={} executedBy={} err={}",
                            action, feedbackId, targetField, executedBy, e.getMessage(), e);
                }
            }
        }
    }

    private static String abbreviate(String s) {
        return s == null ? "" : (s.length() > 300 ? s.substring(0, 300) : s);
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}

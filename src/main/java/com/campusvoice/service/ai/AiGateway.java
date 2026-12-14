package com.campusvoice.service.ai;

import com.campusvoice.constant.AuditAction;
import com.campusvoice.entity.AiAuditLog;
import com.campusvoice.exception.BizException;
import com.campusvoice.mapper.AiAuditLogMapper;
import com.campusvoice.service.ai.dto.*;
import com.campusvoice.service.ai.impl.FallbackAiService;
import com.campusvoice.service.ai.impl.LlmAiService;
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
 * 依据：04_DDD §4.1/§4.2，NFR-A2（降级不崩），NFR-O2（耗时与成败指标）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiGateway {

    private final List<AiService> aiServices;
    private final AiAuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;
    private final FallbackAiService fallback;

    @Value("${ai.enabled:true}") private boolean aiEnabled;

    /** 选出当前 provider：优先非 fallback 的实现，.dto 顺序由 @Order 保证 */
    private AiService primary() {
        if (!aiEnabled) return fallback;
        for (AiService s : aiServices) {
            if (!(s instanceof FallbackAiService) && s.isHealthy()) return s;
        }
        return fallback;
    }

    /** 通用执行：主实现失败 -> 降级 + 审计 */
    private <T> T execute(AuditAction action, Long feedbackId, String promptSnippet,
                          Supplier<T> primaryCall, Supplier<T> fallbackCall) {
        long start = System.currentTimeMillis();
        AiService svc = primary();
        boolean degraded = svc instanceof FallbackAiService;
        try {
            T result = primaryCall.get();
            writeAudit(action, feedbackId, null, null, "CONFIRMED", svc.provider(),
                    (int) (System.currentTimeMillis() - start), true, null, promptSnippet, result);
            return result;
        } catch (Exception e) {
            log.warn("AI {} 调用失败，降级到 fallback: {}", action, e.getMessage());
            T result = fallbackCall.get();
            writeAudit(action, feedbackId, null, null, "MODIFIED", "fallback(degraded)",
                    (int) (System.currentTimeMillis() - start), false, truncate(e.getMessage()), promptSnippet, result);
            return result;
        }
    }

    public ClassificationResult classify(String text, Long feedbackId) {
        AiService svc = primary();
        return execute(AuditAction.CLASSIFY, feedbackId, "classify: " + abbreviate(text),
                () -> svc.classify(text), () -> fallback.classify(text));
    }

    public EmotionResult analyzeEmotion(String text, Long feedbackId) {
        AiService svc = primary();
        return execute(AuditAction.EMOTION, feedbackId, "emotion: " + abbreviate(text),
                () -> svc.analyzeEmotion(text), () -> fallback.analyzeEmotion(text));
    }

    public List<SimilarFeedback> findSimilar(String text, Long excludeId, Long feedbackId) {
        AiService svc = primary();
        return execute(AuditAction.SIMILAR, feedbackId, "similar: " + abbreviate(text),
                () -> svc.findSimilar(text, excludeId), () -> fallback.findSimilar(text, excludeId));
    }

    public List<String> detectSensitive(String text, Long feedbackId) {
        AiService svc = primary();
        return execute(AuditAction.SENSITIVE, feedbackId, "sensitive: " + abbreviate(text),
                () -> svc.detectSensitive(text), () -> fallback.detectSensitive(text));
    }

    public String generateReplyDraft(String content, List<String> templates, Long feedbackId) {
        AiService svc = primary();
        return execute(AuditAction.DRAFT, feedbackId, "draft: " + abbreviate(content),
                () -> svc.generateReplyDraft(content, templates),
                () -> fallback.generateReplyDraft(content, templates));
    }

    public List<String> suggestTags(String prefix) {
        return primary().suggestTags(prefix);
    }

    /** 人工修改 AI 结果 -> 写审计（targetField/humanInput） */
    public void auditManual(AuditAction action, Long feedbackId, String targetField,
                            String oldValue, String newValue, Long adminId) {
        writeAudit(action, feedbackId, targetField, oldValue, "MODIFIED", "human",
                0, true, null, "人工修改: " + targetField, newValue);
    }

    public boolean isHealthy() { return primary().isHealthy(); }
    public String currentProvider() { return primary().provider(); }

    private void writeAudit(AuditAction action, Long feedbackId, String targetField,
                            String oldValue, String humanAction, String provider,
                            int durationMs, boolean success, String errorMsg,
                            String promptSnippet, Object output) {
        try {
            AiAuditLog logRow = new AiAuditLog();
            logRow.setFeedbackId(feedbackId);
            logRow.setActionType(action.name());
            logRow.setTargetField(targetField);
            logRow.setHumanInput(output == null ? null : truncate(String.valueOf(output)));
            logRow.setHumanAction(humanAction);
            logRow.setExecutedBy(null);
            logRow.setAiProvider(provider);
            logRow.setDurationMs(durationMs);
            logRow.setSuccess(success);
            logRow.setErrorMsg(errorMsg);
            logRow.setPromptSnippet(truncate(promptSnippet));
            try {
                logRow.setAiOutput(objectMapper.writeValueAsString(output));
            } catch (Exception ignore) {
                logRow.setAiOutput(String.valueOf(output));
            }
            auditLogMapper.insert(logRow);
        } catch (Exception e) {
            // 审计写入失败不能阻断主流程，但必须留 WARN
            log.warn("审计日志写入失败: action={} err={}", action, e.getMessage());
        }
    }

    private static String abbreviate(String s) {
        return s == null ? "" : (s.length() > 300 ? s.substring(0, 300) : s);
    }
    private static String truncate(String s) {
        if (s == null) return null;
        return s.length() > 500 ? s.substring(0, 500) : s;
    }
}

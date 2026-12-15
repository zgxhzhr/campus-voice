package com.campusvoice.service;

import com.campusvoice.constant.AuditAction;
import com.campusvoice.entity.AiAuditLog;
import com.campusvoice.mapper.AiAuditLogMapper;
import com.campusvoice.service.ai.AiGateway;
import com.campusvoice.service.ai.AiService;
import com.campusvoice.service.ai.dto.ClassificationResult;
import com.campusvoice.service.ai.dto.EmotionResult;
import com.campusvoice.service.ai.dto.SimilarFeedback;
import com.campusvoice.service.ai.impl.FallbackAiService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** P0-5 / P1-1：审计字段完整（feedbackId/executedBy/old_value/超长截断）、provider 单次解析与健康缓存 */
@ExtendWith(MockitoExtension.class)
class AiGatewayAuditTest {

    @Mock private AiAuditLogMapper auditLogMapper;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final FallbackAiService fallback = new FallbackAiService();

    private AiGateway gateway(AiService... services) {
        AiGateway g = new AiGateway(List.of(services), auditLogMapper, objectMapper, fallback);
        ReflectionTestUtils.setField(g, "aiEnabled", true);
        ReflectionTestUtils.setField(g, "healthCacheSeconds", 60L);
        ReflectionTestUtils.setField(g, "healthBackoffSeconds", 30L);
        return g;
    }

    private AiAuditLog captureInserted() {
        ArgumentCaptor<AiAuditLog> captor = ArgumentCaptor.forClass(AiAuditLog.class);
        verify(auditLogMapper).insert(captor.capture());
        return captor.getValue();
    }

    @Test
    void auditManualRecordsOperatorOldValueAndNewValue() {
        AiGateway g = gateway();
        g.auditManual(AuditAction.MODIFY_STATUS, 10L, "status", "PENDING", "HANDLING", 99L);

        AiAuditLog row = captureInserted();
        assertEquals(10L, row.getFeedbackId());
        assertEquals("MODIFY_STATUS", row.getActionType());
        assertEquals("status", row.getTargetField());
        assertEquals("PENDING", row.getOldValue());
        assertEquals("HANDLING", row.getHumanInput());
        assertEquals("MODIFIED", row.getHumanAction());
        assertEquals(99L, row.getExecutedBy());
        assertNotNull(row.getAiOutput());
        assertTrue(row.getAiOutput().contains("HANDLING"));
    }

    /** 假主实现：记录调用次数，可控成功/失败 */
    static class FakeAi implements AiService {
        final AtomicInteger healthChecks = new AtomicInteger();
        final AtomicInteger calls = new AtomicInteger();
        boolean fail;
        String longDraft;

        @Override public ClassificationResult classify(String text) {
            calls.incrementAndGet();
            if (fail) throw new IllegalStateException("llm down");
            return new ClassificationResult("后勤", 0.88);
        }
        @Override public EmotionResult analyzeEmotion(String text) { return new EmotionResult("NEGATIVE", 0.8, List.of()); }
        @Override public List<SimilarFeedback> findSimilar(String text, Long excludeId) { return List.of(); }
        @Override public List<String> detectSensitive(String text) { return List.of(); }
        @Override public String generateReplyDraft(String c, List<String> h) {
            calls.incrementAndGet();
            if (fail) throw new IllegalStateException("llm down");
            return longDraft;
        }
        @Override public List<String> suggestTags(String p) { return List.of(); }
        @Override public boolean isHealthy() { healthChecks.incrementAndGet(); return true; }
        @Override public String provider() { return "fake-llm"; }
    }

    @Test
    void aiCallAuditsFeedbackIdAndTruncatesLongOutputWithinColumnWidth() {
        FakeAi fake = new FakeAi();
        fake.longDraft = "x".repeat(1500);
        AiGateway g = gateway(fake);

        g.generateReplyDraft("意见内容", List.of(), 77L);

        AiAuditLog row = captureInserted();
        assertEquals(77L, row.getFeedbackId());
        assertEquals("DRAFT", row.getActionType());
        assertEquals("CONFIRMED", row.getHumanAction());
        assertEquals("fake-llm", row.getAiProvider());
        assertNull(row.getExecutedBy());
        assertNotNull(row.getHumanInput());
        assertEquals(1000, row.getHumanInput().length());
        assertEquals(0, fake.healthChecks.get(), "正常调用不应额外触发健康探活请求");
    }

    @Test
    void failedPrimaryDegradesOnceAndBacksOffWithoutExtraCalls() {
        FakeAi fake = new FakeAi();
        fake.fail = true;
        AiGateway g = gateway(fake);

        ClassificationResult first = g.classify("食堂饭菜", 88L);
        assertEquals("后勤", first.category());
        AiAuditLog row = captureInserted();
        assertEquals(88L, row.getFeedbackId());
        assertEquals("MODIFIED", row.getHumanAction());
        assertEquals("fallback(degraded)", row.getAiProvider());
        assertFalse(row.getSuccess());
        assertEquals(1, fake.calls.get());

        // 退避期内再次调用直接走 fallback，不再请求故障主实现
        g.classify("食堂饭菜", 89L);
        assertEquals(1, fake.calls.get());
        assertEquals(0, fake.healthChecks.get());
    }

    @Test
    void healthAndProviderReadCacheWithoutCallingLlm() {
        FakeAi fake = new FakeAi();
        AiGateway g = gateway(fake);

        assertTrue(g.isHealthy());
        assertEquals("fake-llm", g.currentProvider());
        assertEquals(0, fake.calls.get());
        assertEquals(0, fake.healthChecks.get());
    }
}

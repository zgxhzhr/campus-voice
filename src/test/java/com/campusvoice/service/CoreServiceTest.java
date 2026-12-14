package com.campusvoice.service;

import com.campusvoice.constant.FeedbackStatus;
import com.campusvoice.exception.BizException;
import com.campusvoice.service.ai.impl.FallbackAiService;
import com.campusvoice.util.ValidationUtil;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 核心服务单元测试（对应 06_测试计划 TC-B1/TC-B2）：
 * 脱敏不可逆、加密可逆、状态机规则、AI 降级、XSS 转义。
 */
class CoreServiceTest {

    @Test
    void masking_isIrreversible_andSaltChangesResult() {
        MaskingService svc = new MaskingService();
        ReflectionTestUtils.setField(svc, "pepper", "test-pepper");
        String saltA = svc.generatePerUserSalt();
        String saltB = svc.generatePerUserSalt();
        assertNotEquals(saltA, saltB, "每次生成的盐应不同");
        assertEquals(64, saltA.length(), "salt 应为 64 hex");
        String h1 = svc.hashStudentId("2026123456", saltA);
        String h2 = svc.hashStudentId("2026123456", saltA);
        assertEquals(h1, h2, "相同输入+盐应得到相同哈希");
        assertNotEquals(h1, svc.hashStudentId("2026123456", saltB), "不同盐应得到不同哈希");
        assertEquals(64, h1.length(), "SHA-256 应为 64 hex");
        assertTrue(svc.isAlreadyHashed(h1));
        assertFalse(svc.isAlreadyHashed("2026123456"));
    }

    @Test
    void encryption_isReversible_andIvRandom() {
        // 32 字节密钥的 Base64
        String key = java.util.Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        EncryptionService svc = new EncryptionService(key);
        String[] a = svc.encrypt("student@example.edu.cn");
        String[] b = svc.encrypt("student@example.edu.cn");
        assertEquals("student@example.edu.cn", svc.decrypt(a[0], a[1]));
        assertNotEquals(a[1], b[1], "每次加密 IV 应随机");
        assertNotEquals(a[0], b[0], "相同明文的密文应不同");
    }

    @Test
    void encryption_rejectsTamperedCipher() {
        String key = java.util.Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        EncryptionService svc = new EncryptionService(key);
        String[] enc = svc.encrypt("test@example.com");
        assertThrows(SecurityException.class, () -> svc.decrypt(enc[0] + "AA", enc[1]));
    }

    @Test
    void stateMachine_allowsOnlyValidTransitions() {
        StateMachine sm = new StateMachine();
        assertTrue(sm.canTransition(FeedbackStatus.PENDING.name(), FeedbackStatus.HANDLING.name()));
        assertTrue(sm.canTransition(FeedbackStatus.REPLIED.name(), FeedbackStatus.HANDLING.name()));
        assertFalse(sm.canTransition(FeedbackStatus.PENDING.name(), FeedbackStatus.REPLIED.name()));
        assertFalse(sm.canTransition(FeedbackStatus.CLOSED.name(), FeedbackStatus.HANDLING.name()));
        assertFalse(sm.canTransition(FeedbackStatus.MERGED.name(), FeedbackStatus.PENDING.name()));
        assertThrows(BizException.class, () -> sm.assertTransition("PENDING", "CLOSED"));
    }

    @Test
    void fallbackAi_classifiesAndAnalyzesEmotion() {
        FallbackAiService ai = new FallbackAiService();
        assertEquals("后勤", ai.classify("食堂饭菜里有头发").category());
        assertEquals("设施", ai.classify("宿舍空调坏了 走廊灯不亮").category());
        assertEquals("NEGATIVE", ai.analyzeEmotion("非常不满，服务太差了").polarity());
        assertEquals("POSITIVE", ai.analyzeEmotion("感谢，希望改进").polarity());
        assertFalse(ai.detectSensitive("这是个傻逼").isEmpty());
        assertTrue(ai.detectSensitive("设施需要维修").isEmpty());
        assertTrue(ai.isHealthy());
    }

    @Test
    void validation_escapesHtml() {
        String escaped = ValidationUtil.escapeHtml("<script>alert('x')</script>");
        assertFalse(escaped.contains("<script>"));
        assertTrue(escaped.contains("&lt;"));
        assertThrows(BizException.class, () -> ValidationUtil.requireEmail("not-an-email"));
        assertThrows(BizException.class, () -> ValidationUtil.requireCode("123"));
    }
}

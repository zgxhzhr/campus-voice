package com.campusvoice.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/** v1.2：MaskingService 拆分——全局 pepper HMAC（归一化判重）与 per-user salt SHA-256（仅脱敏展示） */
class MaskingIdentityTest {

    private MaskingService maskingService;

    @BeforeEach
    void setUp() {
        maskingService = new MaskingService();
        ReflectionTestUtils.setField(maskingService, "pepper", "test-pepper-0123456789");
    }

    @Test
    void normalizesStudentNoNameAndPhone() {
        assertEquals("2023A001", MaskingService.normalizeStudentNo(" 2023a001 "));
        assertEquals("2023A001", MaskingService.normalizeStudentNo("２０２３Ａ００１")); // 全角 NFKC
        assertEquals("张三", MaskingService.normalizeName(" 张 三 "));
        assertEquals("lihua", MaskingService.normalizeName("Li  Hua"));
        assertEquals("13800138000", MaskingService.normalizePhone("+86 138-0013-8000"));
        assertEquals("13800138000", MaskingService.normalizePhone("8613800138000"));
    }

    @Test
    void globalHmacIsStableAcrossEquivalentInputsAndDiffersForOtherValues() {
        String a = maskingService.hmacIdentity("student_no", MaskingService.normalizeStudentNo("2023a001"));
        String b = maskingService.hmacIdentity("student_no", MaskingService.normalizeStudentNo(" 2023A001 "));
        String c = maskingService.hmacIdentity("student_no", MaskingService.normalizeStudentNo("2023a002"));
        assertEquals(a, b);
        assertNotEquals(a, c);
        assertEquals(64, a.length());
        // 不同字段带 kind 前缀，避免跨字段撞哈希
        assertNotEquals(maskingService.hmacIdentity("phone", "2023A001"),
                maskingService.hmacIdentity("student_no", "2023A001"));
    }

    @Test
    void displayHashUsesPerUserSaltAndIsNotStableAcrossUsers() {
        String salt1 = "salt-one";
        String salt2 = "salt-two";
        String h1 = maskingService.hashForDisplay("phone", "13800138000", salt1);
        String h2 = maskingService.hashForDisplay("phone", "13800138000", salt2);
        assertNotEquals(h1, h2);
        assertEquals(h1, maskingService.hashForDisplay("phone", "13800138000", salt1));
        assertNotEquals(h1, maskingService.hmacIdentity("phone", "13800138000"));
    }
}

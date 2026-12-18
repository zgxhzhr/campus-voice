package com.campusvoice.service;

import com.campusvoice.constant.RiskAction;
import com.campusvoice.entity.RiskActionLog;
import com.campusvoice.exception.BizException;
import com.campusvoice.exception.ErrorCode;
import com.campusvoice.mapper.RiskActionLogMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 风控：IP/设备频控、绑定失败限流、每日提交/代催/评论配额 */
@ExtendWith(MockitoExtension.class)
class RiskControlServiceTest {

    @Mock private RiskActionLogMapper logMapper;
    @InjectMocks private RiskControlService riskControlService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(riskControlService, "emailCodeIpPerHour", 2);
        ReflectionTestUtils.setField(riskControlService, "emailCodeDevicePerHour", 3);
        ReflectionTestUtils.setField(riskControlService, "smsIpPerHour", 2);
        ReflectionTestUtils.setField(riskControlService, "smsDevicePerHour", 3);
        ReflectionTestUtils.setField(riskControlService, "smsStudentPerHour", 2);
        ReflectionTestUtils.setField(riskControlService, "dailySubmitPerIp", 2);
        ReflectionTestUtils.setField(riskControlService, "dailySubmitPerDevice", 3);
        ReflectionTestUtils.setField(riskControlService, "dailyUrgeLimit", 2);
        ReflectionTestUtils.setField(riskControlService, "dailyUrgePerIp", 3);
        ReflectionTestUtils.setField(riskControlService, "dailyUrgePerDevice", 4);
        ReflectionTestUtils.setField(riskControlService, "dailyCommentLimit", 2);
        ReflectionTestUtils.setField(riskControlService, "dailyCommentPerIp", 3);
        ReflectionTestUtils.setField(riskControlService, "dailyCommentPerDevice", 4);
        ReflectionTestUtils.setField(riskControlService, "bindFailLimit", 2);
        ReflectionTestUtils.setField(riskControlService, "bindFailWindowMinutes", 15);
        ReflectionTestUtils.setField(riskControlService, "adminLoginIpLimit", 2);
        ReflectionTestUtils.setField(riskControlService, "adminLoginIpWindowMinutes", 15);
        ReflectionTestUtils.setField(riskControlService, "verifyCodeFailIpLimit", 2);
        ReflectionTestUtils.setField(riskControlService, "verifyCodeFailDeviceLimit", 3);
        ReflectionTestUtils.setField(riskControlService, "verifyCodeFailWindowMinutes", 15);
        ReflectionTestUtils.setField(riskControlService, "studentLoginIpLimit", 2);
        ReflectionTestUtils.setField(riskControlService, "studentLoginIpWindowMinutes", 15);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("10.0.0.8");
        req.addHeader("X-Device-Id", "dev-001");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void emailCodeRateLimitedByIpAndDevice() {
        when(logMapper.countByIp(eq(RiskAction.SEND_EMAIL_CODE.name()), eq("10.0.0.8"), any(LocalDateTime.class)))
                .thenReturn(1L);
        when(logMapper.countByDevice(eq(RiskAction.SEND_EMAIL_CODE.name()), eq("dev-001"), any(LocalDateTime.class)))
                .thenReturn(1L);
        assertDoesNotThrow(() -> riskControlService.assertEmailCodeSendAllowed());

        when(logMapper.countByIp(any(), any(), any())).thenReturn(2L);
        BizException e = assertThrows(BizException.class, () -> riskControlService.assertEmailCodeSendAllowed());
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, e.getCode());
        assertNotNull(e.getRetryAfterSeconds());
    }

    @Test
    void smsCodeRateLimitedByStudentIpAndDevice() {
        when(logMapper.countByStudent(eq(RiskAction.SEND_SMS_CODE.name()), eq(7L), any())).thenReturn(0L);
        when(logMapper.countByIp(eq(RiskAction.SEND_SMS_CODE.name()), eq("10.0.0.8"), any())).thenReturn(0L);
        when(logMapper.countByDevice(eq(RiskAction.SEND_SMS_CODE.name()), eq("dev-001"), any())).thenReturn(0L);
        assertDoesNotThrow(() -> riskControlService.assertSmsCodeSendAllowed(7L));

        when(logMapper.countByStudent(any(), any(), any())).thenReturn(2L);
        BizException e = assertThrows(BizException.class, () -> riskControlService.assertSmsCodeSendAllowed(7L));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, e.getCode());
    }

    @Test
    void bindFailuresAreRateLimitedWithRetryAfter() {
        when(logMapper.countByStudent(eq(RiskAction.IDENTITY_BIND_FAIL.name()), eq(7L), any())).thenReturn(1L);
        when(logMapper.countByIp(eq(RiskAction.IDENTITY_BIND_FAIL.name()), eq("10.0.0.8"), any())).thenReturn(0L);
        assertDoesNotThrow(() -> riskControlService.assertBindAllowed(7L));

        when(logMapper.countByStudent(any(), any(), any())).thenReturn(2L);
        BizException e = assertThrows(BizException.class, () -> riskControlService.assertBindAllowed(7L));
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, e.getCode());
        assertEquals(900L, e.getRetryAfterSeconds());
        assertTrue(e.getMessage().contains("绑定失败"));
    }

    @Test
    void adminLoginAndVerifyCodeFailuresAreRateLimited() {
        when(logMapper.countByIp(eq(RiskAction.ADMIN_LOGIN_FAIL.name()), eq("10.0.0.8"), any())).thenReturn(1L);
        assertDoesNotThrow(() -> riskControlService.assertAdminLoginAllowed());
        when(logMapper.countByIp(eq(RiskAction.ADMIN_LOGIN_FAIL.name()), eq("10.0.0.8"), any())).thenReturn(2L);
        BizException admin = assertThrows(BizException.class, () -> riskControlService.assertAdminLoginAllowed());
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, admin.getCode());
        assertEquals(900L, admin.getRetryAfterSeconds());

        reset(logMapper);
        String action = RiskAction.VERIFY_EMAIL_CODE_FAIL.name();
        when(logMapper.countByIp(eq(action), eq("10.0.0.8"), any())).thenReturn(0L);
        when(logMapper.countByDevice(eq(action), eq("dev-001"), any())).thenReturn(0L);
        assertDoesNotThrow(() -> riskControlService.assertVerifyCodeAllowed());
        when(logMapper.countByDevice(eq(action), eq("dev-001"), any())).thenReturn(3L);
        BizException code = assertThrows(BizException.class, () -> riskControlService.assertVerifyCodeAllowed());
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, code.getCode());
    }

    @Test
    void studentPasswordLoginAndSmsVerifyFailuresAreRateLimited() {
        when(logMapper.countByIp(eq(RiskAction.STUDENT_LOGIN_FAIL.name()), eq("10.0.0.8"), any()))
                .thenReturn(2L);
        BizException login = assertThrows(BizException.class, () -> riskControlService.assertStudentLoginAllowed());
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, login.getCode());
        assertEquals(900L, login.getRetryAfterSeconds());

        reset(logMapper);
        String action = RiskAction.VERIFY_SMS_CODE_FAIL.name();
        when(logMapper.countByIp(eq(action), eq("10.0.0.8"), any())).thenReturn(0L);
        when(logMapper.countByDevice(eq(action), eq("dev-001"), any())).thenReturn(3L);
        BizException sms = assertThrows(BizException.class, () -> riskControlService.assertSmsVerifyCodeAllowed());
        assertEquals(ErrorCode.TOO_MANY_REQUESTS, sms.getCode());
    }

    @Test
    void dailyQuotasForSubmitUrgeComment() {
        when(logMapper.countByIp(eq(RiskAction.SUBMIT_FEEDBACK.name()), eq("10.0.0.8"), any())).thenReturn(0L);
        when(logMapper.countByDevice(eq(RiskAction.SUBMIT_FEEDBACK.name()), eq("dev-001"), any())).thenReturn(0L);
        assertDoesNotThrow(() -> riskControlService.assertDailySubmitQuota(7L));
        when(logMapper.countByIp(any(), any(), any())).thenReturn(2L);
        assertEquals(ErrorCode.TOO_MANY_REQUESTS,
                assertThrows(BizException.class, () -> riskControlService.assertDailySubmitQuota(7L)).getCode());

        reset(logMapper);
        when(logMapper.countByStudent(eq(RiskAction.URGE_FEEDBACK.name()), eq(7L), any())).thenReturn(2L);
        assertEquals(ErrorCode.TOO_MANY_REQUESTS,
                assertThrows(BizException.class, () -> riskControlService.assertDailyUrgeQuota(7L)).getCode());

        reset(logMapper);
        when(logMapper.countByStudent(eq(RiskAction.COMMENT_FEEDBACK.name()), eq(7L), any())).thenReturn(0L);
        when(logMapper.countByIp(eq(RiskAction.COMMENT_FEEDBACK.name()), eq("10.0.0.8"), any())).thenReturn(0L);
        when(logMapper.countByDevice(eq(RiskAction.COMMENT_FEEDBACK.name()), eq("dev-001"), any())).thenReturn(0L);
        assertDoesNotThrow(() -> riskControlService.assertDailyCommentQuota(7L));
    }

    @Test
    void recordStoresActionStudentIpAndDevice() {
        riskControlService.record(RiskAction.SUBMIT_FEEDBACK, 7L, "detail");
        ArgumentCaptor<RiskActionLog> captor = ArgumentCaptor.forClass(RiskActionLog.class);
        verify(logMapper).insert(captor.capture());
        RiskActionLog row = captor.getValue();
        assertEquals(RiskAction.SUBMIT_FEEDBACK.name(), row.getAction());
        assertEquals(7L, row.getStudentId());
        assertEquals("10.0.0.8", row.getIp());
        assertEquals("dev-001", row.getDeviceId());
        assertEquals("detail", row.getDetail());
    }
}
